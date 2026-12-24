import json
import tempfile
import unittest
from pathlib import Path

from workpulse_collector.feed import SCHEMA, parse_feed
from workpulse_collector.models import (InvalidJob, Job, canonical_url, dedupe, dedupe_key,
                                        experience_from_title, guess_employment_type,
                                        normalize_company)


class CanonicalUrlTest(unittest.TestCase):
    def test_strips_linkedin_tracking(self):
        u = ("https://qa.linkedin.com/jobs/view/graduate-hire-2027-at-technip-energies-4494790300"
             "?position=1&pageNum=0&refId=abc&trackingId=xyz&trk=public_jobs")
        self.assertEqual(canonical_url(u),
                         "https://qa.linkedin.com/jobs/view/graduate-hire-2027-at-technip-energies-4494790300")

    def test_keeps_meaningful_params_and_drops_utm(self):
        self.assertEqual(canonical_url("http://Example.com/jobs/?id=42&utm_source=x"),
                         "https://example.com/jobs?id=42")

    def test_rejects_non_web(self):
        with self.assertRaises(InvalidJob):
            canonical_url("mailto:hr@example.com")


class DedupeTest(unittest.TestCase):
    def test_company_suffixes_and_case_do_not_split_duplicates(self):
        a = dedupe_key("Junior QA/QC Inspector", "Arabian Specialised Materials Co. WLL", "Doha, Qatar")
        b = dedupe_key("junior qa qc inspector", "ARABIAN SPECIALISED MATERIALS", "Doha")
        self.assertEqual(a, b)

    def test_different_city_is_a_different_job(self):
        self.assertNotEqual(dedupe_key("Engineer", "GHD", "Doha"), dedupe_key("Engineer", "GHD", "Dubai"))

    def test_prefers_verified_record(self):
        weak = Job("Graduate Engineer", "STATS Group", "https://a.example/1", "x", city="Doha")
        strong = Job("Graduate Engineer", "STATS Group", "https://b.example/1", "y", city="Doha",
                     verification="verified")
        kept = dedupe([weak, strong])
        self.assertEqual(len(kept), 1)
        self.assertEqual(kept[0].verification, "verified")

    def test_normalize_company(self):
        self.assertEqual(normalize_company("Mannai Corporation QPSC"), "mannai")


class ValidationTest(unittest.TestCase):
    def test_requires_title_company_url(self):
        with self.assertRaises(InvalidJob):
            Job("", "Co", "https://x.example", "s").validated()
        with self.assertRaises(InvalidJob):
            Job("T", "Co", "", "s").validated()

    def test_unknown_vocab_becomes_none_not_guess(self):
        j = Job("T", "Co", "https://x.example/j", "s", employment_type="sometimes",
                experience_level="guru", country="Qatar", posted_at="last week").validated()
        self.assertIsNone(j.employment_type)
        self.assertIsNone(j.experience_level)
        self.assertIsNone(j.country)
        self.assertIsNone(j.posted_at)

    def test_dates(self):
        j = Job("T", "Co", "https://x.example/j", "s", posted_at="2026-12-13T08:00:00Z",
                deadline="1767225600000").validated()
        self.assertEqual(j.posted_at, "2026-12-13")
        self.assertEqual(j.deadline, "2026-01-01")

    def test_title_heuristics_only_use_explicit_words(self):
        self.assertEqual(experience_from_title("Graduate Hire 2027"), "entry")
        self.assertEqual(experience_from_title("Senior Process Engineer"), "senior")
        self.assertIsNone(experience_from_title("Process Engineer"))
        self.assertEqual(guess_employment_type("Permanent"), "full_time")
        self.assertIsNone(guess_employment_type("N/A"))


class FeedTest(unittest.TestCase):
    def _write(self, doc):
        d = Path(tempfile.mkdtemp())
        p = d / "feed.json"
        p.write_text(json.dumps(doc), encoding="utf-8")
        return p

    def test_valid_and_rejected_entries(self):
        p = self._write({"schema": SCHEMA, "generator": "test", "jobs": [
            {"title": "A", "company": "B", "apply_url": "https://x.example/1", "source": "s",
             "track": "6 Teaching"},
            {"title": "No link", "company": "B", "source": "s"},
            "not an object"]})
        r = parse_feed(p)
        self.assertEqual(len(r.jobs), 1)
        self.assertEqual(r.jobs[0].extra["track"], "6 Teaching")
        self.assertEqual(len(r.errors), 2)

    def test_wrong_schema_rejected(self):
        r = parse_feed(self._write({"schema": "other", "jobs": []}))
        self.assertTrue(r.errors)


if __name__ == "__main__":
    unittest.main()
