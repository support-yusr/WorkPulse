package app.workpulse.sync

import app.workpulse.core.AuthSession
import app.workpulse.data.db.AppEventEntity
import app.workpulse.data.db.DailyReportEntity
import app.workpulse.data.db.DailyUsageEntity
import app.workpulse.data.remote.Supabase
import app.workpulse.testing.TestEnv
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActivitySyncTest {
    private val server = MockWebServer()
    private val db = TestEnv.db()
    private val settings = TestEnv.settings()
    private val requests = CopyOnWriteArrayList<Pair<RecordedRequest, String>>()
    private var failNextUsage = 0
    private var expireFirstCall = false
    private val now = 1_800_000_000_000L
    private lateinit var sync: ActivitySync

    @Before fun setUp() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                requests += request to body
                val path = request.path!!
                return when {
                    path.startsWith("/auth/v1/token?grant_type=refresh_token") -> MockResponse().setResponseCode(200).setBody(
                        """{"access_token":"fresh-token","refresh_token":"r2","expires_in":3600,"user":{"id":"u1","email":"me@example.com"}}""")
                    expireFirstCall && request.getHeader("Authorization") == "Bearer old-token" -> MockResponse().setResponseCode(401).setBody("{}")
                    path.startsWith("/rest/v1/app_usage") && failNextUsage > 0 -> { failNextUsage--; MockResponse().setResponseCode(503).setBody("busy") }
                    request.method == "POST" -> MockResponse().setResponseCode(201)
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }
        server.start()
        val api = Supabase(settings, server.url("/").toString().trimEnd('/'), "sb_publishable_test", clock = { now })
        sync = ActivitySync(db, api, settings, registerDevice = {}, clock = { now })
        settings.saveSession(AuthSession("old-token", "r1", now + 3_600_000, "u1", "me@example.com"))
        db.usage().upsertDaily(listOf(DailyUsageEntity("id-1", "2026-12-24", "com.whatsapp", "WhatsApp", now - 1000, now, 600_000, 3, "Asia/Qatar", now)))
        db.events().insert(listOf(AppEventEntity("ev-1", "installed", "com.b", "B", "1.0", now, "reconciliation", false, now)))
        db.reports().upsert(DailyReportEntity("rep-1", "2026-12-24", "Asia/Qatar", 600_000, 1, 3, 1, 0, 0, "[]", now))
    }

    @After fun tearDown() = server.shutdown()

    private fun posts(table: String) = requests.filter { it.first.method == "POST" && it.first.path!!.startsWith("/rest/v1/$table") }

    @Test fun uploadsOnceThenNothingPending() = runBlocking {
        val r = sync.run()
        assertEquals(SyncOutcome.Ok(3), r)
        assertEquals(1, posts("app_usage").size)
        assertTrue(posts("app_usage").single().second.contains("\"id\":\"id-1\""))
        assertTrue(posts("app_usage").single().second.contains("\"user_id\":\"u1\""))
        assertEquals("sb_publishable_test", posts("app_usage").single().first.getHeader("apikey"))
        assertEquals("Bearer old-token", posts("app_usage").single().first.getHeader("Authorization"))
        assertTrue(posts("app_events").single().first.getHeader("Prefer")!!.contains("ignore-duplicates"))
        requests.clear()
        assertEquals(SyncOutcome.Ok(0), sync.run())
        assertTrue(posts("app_usage").isEmpty() && posts("app_events").isEmpty() && posts("daily_activity_reports").isEmpty())
    }

    @Test fun serverErrorKeepsDataAndRetrySendsSameIds() = runBlocking {
        failNextUsage = 1
        val first = sync.run()
        assertTrue(first is SyncOutcome.Retry)
        assertEquals(1, db.usage().pendingDaily(10).size)
        val firstBody = posts("app_usage").single().second
        requests.clear()
        assertEquals(SyncOutcome.Ok(3), sync.run())
        assertEquals("identical payload, so the upsert can't duplicate", firstBody, posts("app_usage").single().second)
        assertTrue(db.usage().pendingDaily(10).isEmpty())
    }

    @Test fun expiredTokenIsRefreshedAndRequestRetried() = runBlocking {
        expireFirstCall = true
        assertEquals(SyncOutcome.Ok(3), sync.run())
        assertTrue(requests.any { it.first.path!!.contains("grant_type=refresh_token") })
        assertEquals("Bearer fresh-token", posts("app_usage").last().first.getHeader("Authorization"))
        assertEquals("fresh-token", settings.currentSession()!!.accessToken)
    }

    @Test fun signedOutSkipsWithoutNetwork() = runBlocking {
        settings.saveSession(null)
        assertEquals(SyncOutcome.Skipped, sync.run())
        assertTrue(requests.isEmpty())
    }

    @Test fun uploadsCanBeSwitchedOff() = runBlocking {
        settings.setUploadActivity(false)
        assertEquals(SyncOutcome.Skipped, sync.run())
        assertTrue(requests.isEmpty())
    }
}
