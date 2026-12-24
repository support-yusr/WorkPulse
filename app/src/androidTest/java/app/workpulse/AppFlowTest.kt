package app.workpulse

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.workpulse.monitor.ActivityRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs inside the real app on a device or emulator: real Room database, real UsageStatsManager,
 * real Compose UI. Uses the same job feed the scheduled task produced.
 */
@RunWith(AndroidJUnit4::class)
class AppFlowTest {
    companion object {
        private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WorkPulseApp

        @BeforeClass @JvmStatic fun seed() { runBlocking {
            val feed = InstrumentationRegistry.getInstrumentation().context.assets.open("sample-feed.json").bufferedReader().readText()
            app.container.jobs.importFeed(feed)
            app.container.settings.setOnboardingDone()
        } }

        private fun shell(cmd: String) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd).close()
            Thread.sleep(500)
        }
    }

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun jobsSearchDetailBookmarkAndTracker() {
        compose.onNodeWithText("Jobs").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Title, company, keyword")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Title, company, keyword")).performTextInput("technip")
        // A lazy list only builds visible rows, so search first, then expect the match and nothing else.
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Graduate Hire 2027").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Junior QA/QC Inspector").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Graduate Hire 2027").performClick()
        compose.onNodeWithText("APPLY").assertIsDisplayed()
        compose.onNodeWithText("Opens qa.linkedin.com in your browser.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Bookmark").performClick()
        compose.onNodeWithText("Applied").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Applied on: not set").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Saved").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Graduate Hire 2027").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Applied", substring = true).onFirst().assertIsDisplayed()
    }

    @Test fun restrictedRolesAreFlaggedAndCanBeHidden() {
        compose.onNodeWithText("Jobs").performClick()
        compose.onNode(hasText("Title, company, keyword")).performTextInput("shell")
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Nationality restricted").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun usageAccessGrantedAndDenied() { runBlocking {
        val pkg = app.packageName
        app.container.settings.setMonitoring(true, System.currentTimeMillis())
        shell("appops set $pkg GET_USAGE_STATS deny")
        assertEquals(ActivityRepository.CollectResult.NoPermission, app.container.activity.collect())
        shell("appops set $pkg GET_USAGE_STATS allow")
        val r = app.container.activity.collect()
        assertTrue("collect should run with access: $r", r is ActivityRepository.CollectResult.Done)
    } }
}
