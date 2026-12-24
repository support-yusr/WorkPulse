package app.workpulse.jobs

import app.workpulse.data.db.JobEntity
import app.workpulse.data.db.TrackedJobEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class JobSearchTest {
    private fun job(id: String, title: String, country: String? = "QA", posted: String? = "2026-12-20", exp: String? = null,
                    restricted: Boolean = false, status: String = "active", deadline: String? = null, company: String = "Co") = JobEntity(
        id, "k$id", "remote", null, title, company, "Doha, Qatar", "Doha", country, "full_time", exp, null, null,
        "summary about $title", posted, deadline, "https://x.example/$id", "LinkedIn", null, "verified", null,
        if (restricted) "Posting states: Qatarization" else null, null, status, id.hashCode().toLong(), null)

    private val today = LocalDate.of(2026, 12, 24)
    private val jobs = listOf(
        job("1", "Graduate Engineer", exp = "entry", posted = "2026-12-23"),
        job("2", "Senior Engineer", exp = "senior", posted = "2026-12-01"),
        job("3", "Teller", restricted = true),
        job("4", "Analyst", country = "SA"),
        job("5", "Old role", status = "expired"),
        job("6", "Lab Instructor", posted = null, deadline = "2027-01-05", company = "HBKU"),
    )

    @Test fun defaultsToQatarAndHidesExpired() {
        val r = JobSearch.apply(jobs, emptyMap(), JobFilter(), today).map { it.job.id }
        assertEquals(listOf("1", "3", "2", "6"), r)
    }

    @Test fun keywordAcrossFields() {
        assertEquals(listOf("6"), JobSearch.apply(jobs, emptyMap(), JobFilter(query = "hbku lab"), today).map { it.job.id })
    }

    @Test fun experienceRestrictionAndRecency() {
        val f = JobFilter(experienceLevels = setOf("entry"), hideRestricted = true, postedWithinDays = 7)
        assertEquals(listOf("1"), JobSearch.apply(jobs, emptyMap(), f, today).map { it.job.id })
    }

    @Test fun allCountriesAndDeadlineSort() {
        val r = JobSearch.apply(jobs, emptyMap(), JobFilter(country = null, sort = SortOrder.DEADLINE), today)
        assertEquals("6", r.first().job.id)
        assertEquals(5, r.size)
    }

    @Test fun carriesTrackerState() {
        val t = TrackedJobEntity("1", "app-1", true, "applied", null, "2026-12-24", 1)
        assertEquals("applied", JobSearch.apply(jobs, mapOf("1" to t), JobFilter(), today).first { it.job.id == "1" }.tracked?.status)
    }
}
