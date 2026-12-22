package fr.deckandroid.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetPageTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun widgetHeaderOpensRequestedModeFromColdAndAlreadyOpenApp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val original = DeckData.lastPage(context)
        var activity: MainActivity? = null
        try {
            DeckData.setLastPage(context, "music")
            val nav = deckPageIntent(context, "nav")
            val music = deckPageIntent(context, "music")
            assertNotEquals(nav.data, music.data)
            // Launch the exact explicit activity intent that Glance supplies, rather than wrapping
            // it in ActivityScenario's synthetic task (which can intercept onNewIntent/teardown).
            activity = instrumentation.startActivitySync(nav) as MainActivity
            compose.onNodeWithTag("nav-slot-1").assertIsDisplayed()
            compose.onNodeWithText("Bibliothèque  ›").performClick()
            compose.onNodeWithText("Bibliothèque GPS").assertIsDisplayed()
            context.startActivity(music)
            compose.waitUntil(5_000) { DeckData.lastPage(context) == "music" }
            compose.onNodeWithTag("music-slot-1").assertIsDisplayed()
            compose.onNodeWithTag("open-improvement-notebook").assertIsDisplayed()
            instrumentation.runOnMainSync {
                val resumed = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>()
                assertEquals("Only one main activity must be resumed", 1, resumed.size)
                assertSame("Widget should reuse the same task and activity", activity, resumed.single())
            }
        } finally {
            instrumentation.runOnMainSync { activity?.finishAndRemoveTask() }
            instrumentation.waitForIdleSync()
            DeckData.setLastPage(context, original)
        }
    }
}
