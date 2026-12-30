package fr.deckandroid.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationSlotsTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun longPressClearsAndReassignsOnlyTheSlot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val originalDestinations = DeckData.destinations(context)
        val originalSlots = DeckData.navSlots(context)
        val originalPage = DeckData.lastPage(context)
        val first = Destination(id = "test-destination-a", name = "Adresse Alpha", address = "Adresse de test A", imagePath = "test-cover", tags = listOf("Maison"))
        val second = Destination(id = "test-destination-b", name = "Adresse Beta", address = "Adresse de test B", tags = listOf("Évasion"))
        val library = listOf(first, second)
        try {
            DeckData.saveDestinations(context, library)
            DeckData.saveNavSlots(context, (1..8).map { NavSlot(it, if (it <= 2) first.id else "") })
            DeckData.setLastPage(context, "nav")

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.onNodeWithTag("nav-slot-1").assertIsDisplayed()
                compose.onNodeWithTag("nav-slot-1").performTouchInput { longClick() }
                compose.onNodeWithText("Charger la destination 1").assertIsDisplayed()
                compose.onNodeWithTag("nav-app-waze").assertIsDisplayed().performClick()
                compose.waitForIdle()
                assertEquals(first.copy(app = "waze"), DeckData.destinations(context).first())
                assertEquals(first.id, DeckData.navSlots(context).first { it.index == 2 }.destinationId)
                // Changing the active GPS keeps this picker open with the selection highlighted.
                compose.onNodeWithText("Charger la destination 1").assertIsDisplayed()
                compose.onNodeWithTag("nav-app-waze").assertIsSelected()
                compose.onNodeWithTag("nav-app-abrp").assertIsNotEnabled()
                compose.onNodeWithTag("source-filter-toggle").assertDoesNotExist()
                compose.onNodeWithTag("nav-app-maps").performClick()
                compose.onNodeWithTag("nav-app-maps").assertIsSelected()
                compose.onNodeWithText("Emplacement vide").performClick()
                compose.waitForIdle()
                assertEquals(library, DeckData.destinations(context))
                assertEquals("", DeckData.navSlots(context).first { it.index == 1 }.destinationId)
                assertEquals(first.id, DeckData.navSlots(context).first { it.index == 2 }.destinationId)

                compose.onNodeWithTag("nav-slot-1").performTouchInput { longClick() }
                compose.onNodeWithText("Charger la destination 1").assertIsDisplayed()
                compose.onNodeWithTag("destination-search").performTextInput("evasion test B")
                compose.onNodeWithTag("destination-row-test-destination-a").assertDoesNotExist()
                compose.onNodeWithTag("destination-row-test-destination-b").performClick()
                compose.waitForIdle()
                assertEquals(library, DeckData.destinations(context))
                assertEquals(second.id, DeckData.navSlots(context).first { it.index == 1 }.destinationId)
                assertEquals(first.id, DeckData.navSlots(context).first { it.index == 2 }.destinationId)

                scenario.recreate()
                compose.onNodeWithTag("nav-slot-1").assertIsDisplayed()
                compose.onNodeWithText("Adresse Beta").assertIsDisplayed()
                compose.onNodeWithTag("open-library").performClick()
                compose.onNodeWithText("Bibliothèque GPS").assertIsDisplayed()
                compose.onNodeWithText("Adresse Alpha").assertIsDisplayed()
                compose.onNodeWithText("Adresse Beta").assertIsDisplayed()
            }
        } finally {
            // Keep any pre-existing test-device data untouched after the test.
            DeckData.saveDestinations(context, originalDestinations)
            DeckData.saveNavSlots(context, originalSlots)
            DeckData.setLastPage(context, originalPage)
        }
    }
}
