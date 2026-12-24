package app.workpulse.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Vectors computed by collector/workpulse_collector/models.py: phone and server must agree. */
class JobKeysTest {
    @Test fun matchesPythonCollector() {
        assertEquals("7d78af79a321c1a3c063cd7c7da40a2d", JobKeys.dedupeKey("Junior QA/QC Inspector", "Arabian Specialised Materials Co. WLL", "Doha"))
        assertEquals("c1961946808fe7a0af8f70689984f223", JobKeys.dedupeKey("Graduate Hire 2027", "Technip Energies", "Doha"))
        assertEquals("1162a1a23b6b6ba7fd425dcfba5c59ad", JobKeys.dedupeKey("Laboratory Instructor - College of Science & Engineering", "Hamad Bin Khalifa University", "Doha"))
        assertEquals("71158fabd9d2403341ebbf63221346be", JobKeys.dedupeKey("Sr. E&I Inspector (Offshore)", "SGS", "Doha"))
        assertEquals("e2db39034c4365367c2fa780265861cc", JobKeys.dedupeKey("Ingénieur Électricité [REQ-1234]", "Société Générale S.A.", "Alger, Algérie"))
        assertEquals("810670b2cbff11af8167e7fa51443464", JobKeys.dedupeKey("Teller (Qatari & children of Qatari mother)", "Commercial Bank", ""))
    }

    @Test fun duplicatesCollapse() {
        assertEquals(JobKeys.dedupeKey("Junior QA/QC Inspector", "Arabian Specialised Materials Co. WLL", "Doha, Qatar"),
            JobKeys.dedupeKey("junior qa qc inspector", "ARABIAN SPECIALISED MATERIALS", "Doha"))
    }

    @Test fun canonicalUrlStripsTracking() {
        assertEquals("https://qa.linkedin.com/jobs/view/graduate-hire-2027-at-technip-energies-4494790300",
            JobKeys.canonicalUrl("https://qa.linkedin.com/jobs/view/graduate-hire-2027-at-technip-energies-4494790300?position=1&pageNum=0&refId=x&trackingId=y&trk=z"))
        assertEquals("https://example.com/jobs?id=42", JobKeys.canonicalUrl("http://Example.com/jobs/?id=42&utm_source=x"))
        assertNull(JobKeys.canonicalUrl("mailto:hr@example.com"))
        assertNull(JobKeys.canonicalUrl("not a url"))
    }
}
