package app.workpulse.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JobImporterTest {
    private val importer = JobImporter(clock = { 1_000L })

    @Test fun readsJsonLdJobPosting() {
        val html = """<html><head><script type="application/ld+json">
            {"@context":"https://schema.org","@graph":[{"@type":"Organization","name":"x"},{"@type":"JobPosting",
            "title":"Graduate Engineer","hiringOrganization":{"@type":"Organization","name":"STATS Group"},
            "datePosted":"2026-12-15T08:00:00Z","validThrough":"2027-01-31","employmentType":"FULL_TIME",
            "description":"&lt;p&gt;Rotation through &lt;b&gt;departments&lt;/b&gt;.&lt;/p&gt;",
            "jobLocation":{"@type":"Place","address":{"addressLocality":"Doha","addressCountry":"QA"}}}]}
            </script></head></html>"""
        val d = importer.parsePage(html, "https://example.com/jobs/1")
        assertEquals("Graduate Engineer", d.title)
        assertEquals("STATS Group", d.company)
        assertEquals("QA", d.country)
        assertEquals("2026-12-15", d.postedAt)
        assertEquals("2027-01-31", d.deadline)
        assertEquals("full_time", d.employmentType)
        assertEquals("entry", d.experienceLevel)
        assertEquals("Rotation through departments.", d.summary)
        assertTrue(d.verified)
    }

    @Test fun pageWithoutDataOnlySuggestsTitle() {
        val d = importer.parsePage("""<html><head><meta property="og:title" content="Sales Engineer | Hilti"></head></html>""", "https://example.com/j")
        assertEquals("Sales Engineer | Hilti", d.title)
        assertEquals("", d.company) // not guessed
        assertFalse(d.verified)
        assertNotNull(d.note)
    }

    @Test fun importsTheRealScheduledTaskFeed() {
        val text = javaClass.classLoader!!.getResource("sample-feed.json").readText()
        val r = importer.parseFeed(text)
        assertTrue(r.errors.isEmpty())
        assertEquals(19, r.jobs.size)
        val technip = r.jobs.first { it.company == "Technip Energies" }
        assertEquals("QA", technip.country)
        assertEquals("verified", technip.verification)
        assertNull(technip.postedAt) // the feed honestly had no absolute date
        val shell = r.jobs.first { it.company == "Shell" }
        assertNotNull(shell.nationalityRestriction)
        assertTrue(r.jobs.first { it.company.startsWith("Arabian") }.extraJson!!.contains("salary_text"))
    }

    @Test fun rejectsBadFeedEntries() {
        val r = importer.parseFeed("""{"schema":"workpulse.jobfeed/1","jobs":[{"title":"x","company":"y","source":"s","apply_url":"ftp://bad"},{"title":"ok","company":"c","source":"s","apply_url":"https://a.example/1"}]}""")
        assertEquals(1, r.jobs.size)
        assertEquals(1, r.errors.size)
        assertEquals(1, importer.parseFeed("""{"schema":"nope"}""").errors.size)
    }

    @Test fun manualEntityIsKeyedPerUser() {
        val e = importer.toEntity(JobDraft(title = "Analyst", company = "Acme", location = "Doha, Qatar", applyUrl = "https://acme.example/j?utm_source=x"), "user-1")
        assertTrue(e.dedupeKey.startsWith("user:user-1:"))
        assertEquals("https://acme.example/j", e.applyUrl)
        assertTrue(e.pendingUpload)
        assertEquals("unverified", e.verification)
    }

    @Test fun restrictionWording() {
        assertNotNull(Restrictions.find("Banking Officer (Qatarization)"))
        assertNotNull(Restrictions.find("Engineer - Saudi Nationals Only"))
        assertNull(Restrictions.find("Graduate Hire 2027"))
    }
}
