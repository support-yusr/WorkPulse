package app.workpulse.jobs

import androidx.room.withTransaction
import app.workpulse.core.Ids
import app.workpulse.core.SettingsStore
import app.workpulse.data.db.AppDatabase
import app.workpulse.data.db.JobEntity
import app.workpulse.data.db.SyncLogEntity
import app.workpulse.data.db.TrackedJobEntity
import app.workpulse.data.remote.ApiError
import app.workpulse.data.remote.JobApplicationDto
import app.workpulse.data.remote.JobDto
import app.workpulse.data.remote.NotSignedIn
import app.workpulse.data.remote.SavedJobDto
import app.workpulse.data.remote.Supabase
import app.workpulse.data.remote.SupabaseJson
import app.workpulse.data.remote.orThrow
import app.workpulse.sync.SyncOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.io.IOException
import java.time.Instant

val TRACKER_STATUSES = listOf("interested", "saved", "applied", "interview", "assessment", "rejected", "offer", "closed")

class JobRepository(
    private val db: AppDatabase,
    private val supabase: Supabase?,
    private val settings: SettingsStore,
    val importer: JobImporter = JobImporter(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun observe(filter: Flow<JobFilter>): Flow<List<JobItem>> =
        combine(db.jobs().observeAll(), db.tracker().observeAll(), filter) { jobs, tracked, f ->
            JobSearch.apply(jobs, tracked.associateBy { it.jobId }, f)
        }

    fun observeAllJobs() = db.jobs().observeAll()
    fun observeJob(id: String) = db.jobs().observe(id)
    fun observeTracked(id: String) = db.tracker().observe(id)
    fun observeNewest(limit: Int) = db.jobs().observeNewest(limit)

    fun observeTracker(): Flow<List<JobItem>> =
        combine(db.jobs().observeAll(), db.tracker().observeAll()) { jobs, tracked ->
            val byId = jobs.associateBy { it.id }
            tracked.filter { it.bookmarked || it.status != null }
                .mapNotNull { t -> byId[t.jobId]?.let { JobItem(it, t) } }
                .sortedByDescending { it.tracked!!.updatedAtMs }
        }

    // ------------------------------------------------------------------ tracker

    suspend fun toggleBookmark(jobId: String) = updateTracked(jobId) { it.copy(bookmarked = !it.bookmarked) }

    suspend fun setStatus(jobId: String, status: String?) = updateTracked(jobId) { t ->
        val applied = if (status == "applied" && t.appliedOn == null) java.time.LocalDate.now().toString() else t.appliedOn
        t.copy(status = status, appliedOn = applied)
    }

    suspend fun setNotes(jobId: String, notes: String) = updateTracked(jobId) { it.copy(notes = notes.take(5000).ifBlank { null }) }

    suspend fun setAppliedOn(jobId: String, date: String?) = updateTracked(jobId) { it.copy(appliedOn = date) }

    private suspend fun updateTracked(jobId: String, change: (TrackedJobEntity) -> TrackedJobEntity) {
        val cur = db.tracker().get(jobId) ?: TrackedJobEntity(jobId, Ids.random(), false, null, null, null, 0)
        // Strictly newer than both the previous edit and the last sync, even within the same millisecond.
        val version = maxOf(clock(), cur.updatedAtMs + 1, (cur.syncedAtMs ?: 0L) + 1)
        db.tracker().upsert(change(cur).copy(updatedAtMs = version))
    }

    // ------------------------------------------------------------------ imports

    suspend fun saveManual(draft: JobDraft): JobEntity {
        val owner = supabase?.validSession()?.userId
        val entity = importer.toEntity(draft, owner)
        upsertLocal(listOf(entity))
        return db.jobs().byKeys(listOf(entity.dedupeKey)).first()
    }

    suspend fun importFeed(text: String): FeedImport {
        val result = importer.parseFeed(text)
        upsertLocal(result.jobs)
        return result
    }

    suspend fun deleteLocalJob(id: String) {
        val job = db.jobs().get(id) ?: return
        if (job.origin == "remote") return // shared jobs are managed by the collector
        val api = supabase
        if (job.ownerId != null && job.serverUpdatedAt != null && api != null) {
            runCatching { api.rest.delete("jobs", mapOf("id" to "eq.$id")).orThrow() }
        }
        db.jobs().delete(id)
    }

    /**
     * Inserts or refreshes jobs, keeping one row per de-duplication key. When a job already exists under a
     * different id (for example a feed import that the server now also has), the server copy wins and any
     * tracker entry moves to it.
     */
    private suspend fun upsertLocal(incoming: List<JobEntity>) {
        if (incoming.isEmpty()) return
        db.withTransaction {
            val existing = incoming.map { it.dedupeKey }.chunked(500).flatMap { db.jobs().byKeys(it) }.associateBy { it.dedupeKey }
            val rows = ArrayList<JobEntity>()
            for (job in incoming) {
                val old = existing[job.dedupeKey]
                when {
                    old == null -> rows += job
                    old.id == job.id -> rows += job.copy(firstSeenAtMs = old.firstSeenAtMs)
                    job.origin == "remote" -> {
                        // server copy replaces the local one; carry the tracker over
                        db.tracker().get(old.id)?.let { t ->
                            db.tracker().upsert(t.copy(jobId = job.id, updatedAtMs = clock()))
                        }
                        db.jobs().delete(old.id)
                        rows += job.copy(firstSeenAtMs = old.firstSeenAtMs)
                    }
                    else -> rows += old.copy(
                        // a re-import refreshes facts but keeps identity
                        status = job.status, deadline = job.deadline ?: old.deadline, summary = job.summary ?: old.summary,
                        verification = if (job.verification == "verified") "verified" else old.verification,
                        nationalityRestriction = job.nationalityRestriction ?: old.nationalityRestriction,
                    )
                }
            }
            db.jobs().upsert(rows)
        }
    }

    // ------------------------------------------------------------------ sync

    suspend fun sync(): SyncOutcome {
        val api = supabase ?: return SyncOutcome.Skipped
        val session = api.validSession() ?: return SyncOutcome.Skipped
        val started = clock()
        var count = 0
        return try {
            // 1. my manual imports up
            for (job in db.jobs().pendingUploads()) {
                val dto = job.toDto(session.userId)
                api.rest.upsert("jobs", "dedupe_key", SupabaseJson.encodeToJsonElement(listOf(dto))).orThrow()
                db.jobs().markUploaded(job.id)
                count++
            }
            // 2. tracker changes up (idempotent: upsert when set, delete when cleared)
            val remoteIds = HashSet<String>()
            for (t in db.tracker().pending()) {
                val job = db.jobs().get(t.jobId)
                if (job == null || (job.origin != "remote" && job.ownerId == null)) continue // local-only job
                val f = mapOf("user_id" to "eq.${session.userId}", "job_id" to "eq.${t.jobId}")
                if (t.bookmarked) {
                    api.rest.upsert("saved_jobs", "user_id,job_id",
                        SupabaseJson.encodeToJsonElement(listOf(SavedJobDto(session.userId, t.jobId)))).orThrow()
                } else api.rest.delete("saved_jobs", f).orThrow()
                if (t.status != null) {
                    api.rest.upsert("job_applications", "user_id,job_id", SupabaseJson.encodeToJsonElement(listOf(
                        JobApplicationDto(t.applicationId, session.userId, t.jobId, t.status, t.notes, t.appliedOn)))).orThrow()
                } else api.rest.delete("job_applications", f).orThrow()
                db.tracker().markSynced(t.jobId, t.updatedAtMs, clock())
                remoteIds += t.jobId
                count++
            }
            db.tracker().purgeEmptySynced()
            // 3. new and changed jobs down, incrementally by updated_at
            var cursor = db.jobs().remoteCursor()
            while (true) {
                val q = buildMap {
                    put("select", "*"); put("order", "updated_at.asc"); put("limit", "500")
                    cursor?.let { put("updated_at", "gt.$it") }
                }
                val page = api.rest.select("jobs", q).orThrow().orEmpty()
                if (page.isEmpty()) break
                val dtos = page.map { SupabaseJson.decodeFromJsonElement<JobDto>(it) }
                upsertLocal(dtos.map { it.toEntity(clock()) })
                count += dtos.size
                cursor = dtos.last().updatedAt
                if (page.size < 500) break
            }
            // 4. tracker down (other devices), local unsynced edits win
            pullTracker(api, session.userId)
            db.syncLog().insert(SyncLogEntity(0, "jobs", started, clock(), "ok", count, null))
            SyncOutcome.Ok(count)
        } catch (e: NotSignedIn) {
            SyncOutcome.Skipped
        } catch (e: ApiError) {
            db.syncLog().insert(SyncLogEntity(0, "jobs", started, clock(), "failed", count, e.message?.take(500)))
            if (e.retryable) SyncOutcome.Retry(e.message ?: "") else SyncOutcome.Failed(e.message ?: "")
        } catch (e: IOException) {
            db.syncLog().insert(SyncLogEntity(0, "jobs", started, clock(), "failed", count, e.message?.take(500)))
            SyncOutcome.Retry(e.message ?: "network error")
        }
    }

    /**
     * Downloads the shared job list with no account signed in, so jobs are visible to everyone from first
     * launch and can refresh on a daily schedule. Reads public rows only (owner_id is null). Safe to repeat.
     */
    suspend fun refreshJobs(): SyncOutcome {
        val api = supabase ?: return SyncOutcome.Skipped
        val started = clock()
        var count = 0
        return try {
            var cursor = db.jobs().remoteCursor()
            while (true) {
                val q = buildMap {
                    put("select", "*"); put("order", "updated_at.asc"); put("limit", "500"); put("owner_id", "is.null")
                    cursor?.let { put("updated_at", "gt.$it") }
                }
                val page = api.restAnon.select("jobs", q).orThrow().orEmpty()
                if (page.isEmpty()) break
                val dtos = page.map { SupabaseJson.decodeFromJsonElement<JobDto>(it) }
                upsertLocal(dtos.map { it.toEntity(clock()) })
                count += dtos.size
                cursor = dtos.last().updatedAt
                if (page.size < 500) break
            }
            db.syncLog().insert(SyncLogEntity(0, "jobs", started, clock(), "ok", count, null))
            SyncOutcome.Ok(count)
        } catch (e: ApiError) {
            db.syncLog().insert(SyncLogEntity(0, "jobs", started, clock(), "failed", count, e.message?.take(500)))
            if (e.retryable) SyncOutcome.Retry(e.message ?: "") else SyncOutcome.Failed(e.message ?: "")
        } catch (e: IOException) {
            db.syncLog().insert(SyncLogEntity(0, "jobs", started, clock(), "failed", count, e.message?.take(500)))
            SyncOutcome.Retry(e.message ?: "network error")
        }
    }

    /** First-run starter list bundled in the APK, so jobs show instantly even before the first download. */
    suspend fun seedIfEmpty(feedText: String) {
        if (db.jobs().count() > 0) return
        runCatching { importFeed(feedText) }
    }

    private suspend fun pullTracker(api: Supabase, userId: String) {
        // RLS already limits both selects to this user's rows.
        val saved = api.rest.select("saved_jobs", mapOf("select" to "job_id")).orThrow().orEmpty()
            .mapNotNull { (it["job_id"] as? JsonPrimitive)?.contentOrNull }.toSet()
        val apps = api.rest.select("job_applications", mapOf("select" to "*")).orThrow().orEmpty()
            .map { SupabaseJson.decodeFromJsonElement<JobApplicationDto>(it) }.associateBy { it.jobId }
        val pending = db.tracker().pending().map { it.jobId }.toSet()
        val known = (saved + apps.keys).filter { it !in pending && db.jobs().get(it) != null }
        val now = clock()
        db.tracker().upsertAll(known.map { id ->
            val a = apps[id]
            val cur = db.tracker().get(id)
            TrackedJobEntity(id, a?.id ?: cur?.applicationId ?: Ids.random(), id in saved, a?.status, a?.notes, a?.appliedOn, now, now)
        })
    }

    private fun JobEntity.toDto(userId: String) = JobDto(
        id = id, dedupeKey = dedupeKey.replace(Regex("^local:"), "user:$userId:"), ownerId = userId,
        title = title, company = company, location = location, city = city, country = country,
        employmentType = employmentType, experienceLevel = experienceLevel, experienceText = experienceText,
        industry = industry, summary = summary, postedAt = postedAt, deadline = deadline, applyUrl = applyUrl,
        source = source, sourceUrl = sourceUrl, verification = verification, verificationNote = verificationNote,
        nationalityRestriction = nationalityRestriction, status = status,
    )
}

fun JobDto.toEntity(now: Long) = JobEntity(
    id = id, dedupeKey = dedupeKey, origin = if (ownerId == null) "remote" else "manual", ownerId = ownerId,
    title = title, company = company, location = location, city = city, country = country,
    employmentType = employmentType, experienceLevel = experienceLevel, experienceText = experienceText,
    industry = industry, summary = summary, postedAt = postedAt, deadline = deadline, applyUrl = applyUrl,
    source = source, sourceUrl = sourceUrl, verification = verification, verificationNote = verificationNote,
    nationalityRestriction = nationalityRestriction, extraJson = extra?.takeIf { it is JsonObject && it.isNotEmpty() }?.toString(),
    status = status, firstSeenAtMs = firstSeenAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: now,
    serverUpdatedAt = updatedAt,
)
