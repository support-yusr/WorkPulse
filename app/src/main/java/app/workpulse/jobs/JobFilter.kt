package app.workpulse.jobs

import app.workpulse.data.db.JobEntity
import app.workpulse.data.db.TrackedJobEntity
import java.time.LocalDate

enum class SortOrder { NEWEST, DEADLINE }

data class JobFilter(
    val query: String = "",
    val country: String? = "QA",        // null = all countries
    val city: String? = null,
    val company: String? = null,
    val industry: String? = null,
    val experienceLevels: Set<String> = emptySet(),
    val employmentTypes: Set<String> = emptySet(),
    val sources: Set<String> = emptySet(),
    val postedWithinDays: Int? = null,
    val hideRestricted: Boolean = false,
    val hideExpired: Boolean = true,
    val verifiedOnly: Boolean = false,
    val sort: SortOrder = SortOrder.NEWEST,
) {
    val activeCount: Int
        get() = listOf(city != null, company != null, industry != null, experienceLevels.isNotEmpty(),
            employmentTypes.isNotEmpty(), sources.isNotEmpty(), postedWithinDays != null, hideRestricted, verifiedOnly)
            .count { it }
}

data class JobItem(val job: JobEntity, val tracked: TrackedJobEntity?)

object JobSearch {
    /** Filters and sorts in memory: a personal job list is a few thousand rows at most. */
    fun apply(jobs: List<JobEntity>, tracked: Map<String, TrackedJobEntity>, f: JobFilter, today: LocalDate = LocalDate.now()): List<JobItem> {
        val terms = f.query.lowercase().split(Regex("""\s+""")).filter { it.isNotBlank() }
        val oldest = f.postedWithinDays?.let { today.minusDays(it.toLong()).toString() }
        return jobs.asSequence()
            .filter { f.country == null || it.country == f.country || (it.country == null && f.country == "QA" && it.location.orEmpty().contains("Qatar", true)) }
            .filter { f.city == null || it.city.equals(f.city, true) }
            .filter { f.company == null || it.company.equals(f.company, true) }
            .filter { f.industry == null || it.industry.equals(f.industry, true) }
            .filter { f.experienceLevels.isEmpty() || it.experienceLevel in f.experienceLevels }
            .filter { f.employmentTypes.isEmpty() || it.employmentType in f.employmentTypes }
            .filter { f.sources.isEmpty() || it.source in f.sources }
            .filter { oldest == null || (it.postedAt != null && it.postedAt >= oldest) }
            .filter { !f.hideRestricted || it.nationalityRestriction == null }
            .filter { !f.hideExpired || it.status == "active" }
            .filter { !f.verifiedOnly || it.verification == "verified" }
            .filter { job ->
                terms.all { t ->
                    job.title.contains(t, true) || job.company.contains(t, true) ||
                        job.location.orEmpty().contains(t, true) || job.summary.orEmpty().contains(t, true) ||
                        job.industry.orEmpty().contains(t, true)
                }
            }
            .map { JobItem(it, tracked[it.id]) }
            .sortedWith(
                when (f.sort) {
                    SortOrder.NEWEST -> compareByDescending<JobItem> { it.job.postedAt ?: "" }.thenByDescending { it.job.firstSeenAtMs }
                    SortOrder.DEADLINE -> compareBy<JobItem> { it.job.deadline ?: "9999" }.thenByDescending { it.job.postedAt ?: "" }
                },
            )
            .toList()
    }

    /** Distinct values for the filter pickers, most common first. */
    fun facets(jobs: List<JobEntity>, pick: (JobEntity) -> String?): List<String> =
        jobs.mapNotNull(pick).filter { it.isNotBlank() }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
}
