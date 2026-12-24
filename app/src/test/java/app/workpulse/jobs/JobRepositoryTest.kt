package app.workpulse.jobs

import app.workpulse.core.AuthSession
import app.workpulse.data.remote.Supabase
import app.workpulse.sync.SyncOutcome
import app.workpulse.testing.TestEnv
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JobRepositoryTest {
    private val server = MockWebServer()
    private val db = TestEnv.db()
    private val settings = TestEnv.settings()
    private val requests = CopyOnWriteArrayList<Pair<RecordedRequest, String>>()
    private val now = 1_800_000_000_000L
    private lateinit var repo: JobRepository

    // The same Technip job the scheduled task's feed carries; the server has it under its own id.
    private val serverJob = """{"id":"11111111-1111-1111-1111-111111111111","dedupe_key":"c1961946808fe7a0af8f70689984f223",
        "owner_id":null,"title":"Graduate Hire 2027","company":"Technip Energies","location":"Doha, Qatar","city":"Doha",
        "country":"QA","employment_type":"full_time","experience_level":"entry","apply_url":"https://qa.linkedin.com/jobs/view/graduate-hire-2027-at-technip-energies-4494790300",
        "source":"LinkedIn","verification":"verified","status":"active","extra":{},"first_seen_at":"2026-12-23T09:00:00Z","updated_at":"2026-12-23T09:00:00.000001+00:00"}"""

    @Before fun setUp() { runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request to request.body.readUtf8()
                val p = request.path!!
                return when {
                    request.method == "GET" && p.startsWith("/rest/v1/jobs") && !p.contains("updated_at=gt") -> MockResponse().setBody("[$serverJob]")
                    request.method == "GET" -> MockResponse().setBody("[]")
                    request.method == "DELETE" -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(201)
                }
            }
        }
        server.start()
        val api = Supabase(settings, server.url("/").toString().trimEnd('/'), "pk", clock = { now })
        repo = JobRepository(db, api, settings, JobImporter(clock = { now }), clock = { now })
        settings.saveSession(AuthSession("tok", "r", now + 3_600_000, "u1", null))
    } }

    @After fun tearDown() = server.shutdown()

    @Test fun feedImportThenServerCopyMergesAndKeepsTracker() = runBlocking {
        val feed = javaClass.classLoader!!.getResource("sample-feed.json").readText()
        assertEquals(19, repo.importFeed(feed).jobs.size)
        val local = db.jobs().byKeys(listOf("c1961946808fe7a0af8f70689984f223")).single()
        repo.setStatus(local.id, "interested")

        assertTrue(repo.sync() is SyncOutcome.Ok)

        val merged = db.jobs().byKeys(listOf("c1961946808fe7a0af8f70689984f223")).single()
        assertEquals("server copy wins", "11111111-1111-1111-1111-111111111111", merged.id)
        assertEquals("remote", merged.origin)
        assertEquals("tracker moved with it", "interested", db.tracker().get(merged.id)!!.status)
        assertEquals(19, db.jobs().observeAll().first().size)
    }

    @Test fun trackerChangesUploadIdempotently() = runBlocking {
        repo.sync()
        val id = "11111111-1111-1111-1111-111111111111"
        repo.toggleBookmark(id)
        repo.setStatus(id, "applied")
        assertNotNull(db.tracker().get(id)!!.appliedOn)
        requests.clear()
        repo.sync()
        val saved = requests.filter { it.first.method == "POST" && it.first.path!!.startsWith("/rest/v1/saved_jobs") }
        val apps = requests.filter { it.first.method == "POST" && it.first.path!!.startsWith("/rest/v1/job_applications") }
        assertEquals(1, saved.size); assertEquals(1, apps.size)
        assertTrue(apps.single().second.contains("\"status\":\"applied\""))
        assertTrue(apps.single().first.path!!.contains("on_conflict=user_id%2Cjob_id") || apps.single().first.path!!.contains("on_conflict=user_id,job_id"))
        // clearing both sends deletes, not upserts
        repo.toggleBookmark(id); repo.setStatus(id, null)
        requests.clear(); repo.sync()
        assertEquals(2, requests.count { it.first.method == "DELETE" })
    }

    @Test fun manualImportUploadsAsPrivateJob() = runBlocking {
        val job = repo.saveManual(JobDraft(title = "Analyst", company = "Acme", location = "Doha", applyUrl = "https://acme.example/job"))
        assertTrue(job.pendingUpload)
        repo.sync()
        val post = requests.first { it.first.method == "POST" && it.first.path!!.startsWith("/rest/v1/jobs") }
        assertTrue(post.second.contains("\"owner_id\":\"u1\""))
        assertTrue(db.jobs().pendingUploads().isEmpty())
    }

    @Test fun filtersWork() = runBlocking {
        repo.sync()
        val items = repo.observe(flowOf(JobFilter(country = "QA", experienceLevels = setOf("entry")))).first()
        assertEquals(1, items.size)
    }
}
