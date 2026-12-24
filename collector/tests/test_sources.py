import json
import unittest

from workpulse_collector.locations import country_of, wanted
from workpulse_collector.models import Job, nationality_restriction_in
from workpulse_collector.sources import html, jsonld, smartrecruiters


class FakeHttp:
    def __init__(self, pages=None, api=None):
        self.pages, self.api = pages or {}, api or {}

    def page(self, url):
        return self.pages[url]

    def api_json(self, url, body=None):
        for prefix, value in self.api.items():
            if url.startswith(prefix):
                return value
        raise KeyError(url)


class LocationTest(unittest.TestCase):
    def test_countries(self):
        self.assertEqual(country_of("Doha, Doha Municipality, Qatar"), "QA")
        self.assertEqual(country_of("Ras Laffan 2 South, QA"), "QA")
        self.assertEqual(country_of("Al Khobar"), "SA")
        self.assertEqual(country_of("Manama"), "BH")
        self.assertIsNone(country_of("Head office"))

    def test_wanted(self):
        self.assertTrue(wanted("QA", False, ["QA", "SA"], False))
        self.assertFalse(wanted("AE", False, ["QA"], False))
        self.assertTrue(wanted(None, True, ["QA"], True))


class RestrictionTest(unittest.TestCase):
    def test_detects_posting_wording_only(self):
        self.assertIn("Qatarization", nationality_restriction_in("Banking Officer (Qatarization)"))
        self.assertIn("Saudi National", nationality_restriction_in("Senior Engineer (Saudi National)"))
        self.assertIn("Qatari & children of Qatari mother",
                      nationality_restriction_in("Teller (Qatari & children of Qatari mother)"))
        self.assertIsNone(nationality_restriction_in("Graduate Hire 2027", "Open to all graduates"))

    def test_validation_sets_flag(self):
        j = Job("QNB3930 - Associate (Qatarization)", "QNB", "https://x.example/1", "s").validated()
        self.assertTrue(j.nationality_restriction)


class HtmlSourceTest(unittest.TestCase):
    PAGE = ('<h2 class="h5 font-bold">Laboratory Instructor</h2><p>Closing Date: <span class="x"> 28 FEB 2027 </span>'
            '</p><a href="/en/careers/laboratory-instructor">View</a>'
            '<h2 class="h5 font-bold">Research Fellow</h2><p>Closing Date: <span class="x"> 27 DEC 2026 </span>'
            '</p><a href="/en/careers/research-fellow">View</a>')

    def test_cards(self):
        cfg = {"url": "https://u.example/en/careers", "company": "HBKU", "location": "Doha, Qatar",
               "item_pattern": "<h2 class=\"h5[^\"]*\">(?P<title>[^<]+)</h2>.*?Closing Date:\\s*<span[^>]*>\\s*"
                               "(?P<deadline>[^<]+?)\\s*</span>.*?href=\"(?P<url>/en/careers/[a-z0-9-]+)\""}
        jobs = [j.validated() for j in html.collect(FakeHttp(pages={cfg["url"]: self.PAGE}), cfg)]
        self.assertEqual([j.title for j in jobs], ["Laboratory Instructor", "Research Fellow"])
        self.assertEqual(jobs[0].deadline, "2027-02-28")
        self.assertEqual(jobs[1].apply_url, "https://u.example/en/careers/research-fellow")
        self.assertEqual(jobs[0].country, "QA")
        self.assertIsNone(jobs[0].posted_at)  # the page doesn't show one, so we don't invent one


class JsonLdTest(unittest.TestCase):
    def test_reads_jobposting_graph(self):
        data = {"@context": "https://schema.org", "@graph": [{"@type": "JobPosting", "title": "Graduate Engineer",
                "hiringOrganization": {"name": "Acme"}, "datePosted": "2026-12-20", "validThrough": "2027-01-15",
                "employmentType": "FULL_TIME", "url": "https://acme.example/jobs/1",
                "jobLocation": {"address": {"addressLocality": "Doha", "addressCountry": "QA"}}}]}
        page = f'<script type="application/ld+json">{json.dumps(data)}</script>'
        jobs = jsonld.parse_page(page, "https://acme.example/careers", {})
        j = jobs[0].validated()
        self.assertEqual((j.company, j.country, j.employment_type, j.deadline),
                         ("Acme", "QA", "full_time", "2027-01-15"))


class SmartRecruitersTest(unittest.TestCase):
    def test_title_seniority_beats_board_label(self):
        api = {"https://api.smartrecruiters.com/v1/companies/SGS/postings": {"totalFound": 1, "content": [{
            "id": "1", "name": "Sr. E&I Inspector (Offshore)", "releasedDate": "2026-11-30T10:00:00Z",
            "location": {"city": "Doha", "country": "qa", "fullLocation": "Doha, Qatar"},
            "experienceLevel": {"label": "Associate"}, "typeOfEmployment": {"label": "Full-time"},
            "company": {"name": "SGS"}}]}}
        jobs = smartrecruiters.collect(FakeHttp(api=api), {"company_id": "SGS", "countries": ["qa"]})
        j = jobs[0].validated()
        self.assertEqual(j.experience_level, "senior")
        self.assertEqual(j.apply_url, "https://jobs.smartrecruiters.com/SGS/1")


if __name__ == "__main__":
    unittest.main()
