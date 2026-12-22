package fr.deckandroid.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetPageTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun widgetHeaderOpensRequestedModeFromColdAndAlreadyOpenApp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = DeckData.lastPage(context)
        try {
            DeckData.setLastPage(context, "music")
            val nav = deckPageIntent(context, "nav")
            val music = deckPageIntent(context, "music")
            assertNotEquals(nav.data, music.data)
            ActivityScenario.launch<MainActivity>(nav).use { scenario ->
                var originalActivity: MainActivity? = null
                scenario.onActivity { originalActivity = it }
                compose.onNodeWithTag("nav-slot-1").assertIsDisplayed()
                compose.onNodeWithText("Bibliothèque  ›").performClick()
                compose.onNodeWithText("Bibliothèque GPS").assertIsDisplayed()
                context.startActivity(music)
                compose.waitUntil(5_000) { DeckData.lastPage(context) == "music" }
                compose.onNodeWithTag("music-slot-1").assertIsDisplayed()
                compose.onNodeWithTag("open-improvement-notebook").assertIsDisplayed()
                scenario.onActivity { assertSame("Widget should reuse the same task and activity", originalActivity, it) }
            }
        } finally { DeckData.setLastPage(context, original) }
    }
}
