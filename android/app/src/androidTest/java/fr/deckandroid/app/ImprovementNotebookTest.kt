package fr.deckandroid.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

@RunWith(AndroidJUnit4::class)
class ImprovementNotebookTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun notebookIsGlobalAndPersistsAcrossActivityRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val originalNotes = DeckData.improvementNotes(context)
        val originalPage = DeckData.lastPage(context)
        val note = "Ajouter une idée de test.\nConserver le texte après partage."
        try {
            DeckData.saveImprovementNotes(context, "")
            DeckData.setLastPage(context, "music")
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.onNodeWithText("✎ Carnet d’améliorations").assertIsDisplayed().performClick()
                compose.onNodeWithTag("improvement-notebook-text").performTextReplacement(note)
                compose.onNodeWithText("Fermer").performClick()
                compose.waitForIdle()
                assertEquals(note, DeckData.improvementNotes(context))

                // Music library, navigation deck and GPS library share the same notebook.
                compose.onNodeWithText("Bibliothèque  ›").performClick()
                compose.onNodeWithTag("open-improvement-notebook").assertIsDisplayed()
                compose.onNodeWithText("‹ Retour").performClick()
                compose.onNodeWithText("NAVIGATION").performClick()
                compose.onNodeWithTag("open-improvement-notebook").performClick()
                compose.onNodeWithTag("improvement-notebook-text").assertTextContains(note)
                compose.onNodeWithText("Fermer").performClick()
                compose.onNodeWithText("Bibliothèque  ›").performClick()
                compose.onNodeWithTag("open-improvement-notebook").assertIsDisplayed()

                scenario.recreate()
                compose.onNodeWithTag("open-improvement-notebook").performClick()
                compose.onNodeWithTag("improvement-notebook-text").assertTextContains(note)
                compose.onNodeWithText("Fermer").performClick()
                assertEquals(note, DeckData.improvementNotes(context))
            }
        } finally {
            DeckData.saveImprovementNotes(context, originalNotes)
            DeckData.setLastPage(context, originalPage)
        }
    }

    @Test fun notebookIsIncludedInZipAndOlderBackupsDoNotDiscardIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val originalNotes = DeckData.improvementNotes(context)
        try {
            val current = "Idée actuelle"
            DeckData.saveImprovementNotes(context, current)
            val output = ByteArrayOutputStream()
            BackupManager.export(context, output)
            var found = false
            ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name == "settings.json") {
                        assertEquals(current, JSONObject(zip.readBytes().toString(Charsets.UTF_8)).getString(DeckData.IMPROVEMENT_NOTES))
                        found = true
                    }
                    zip.closeEntry()
                }
            }
            assertTrue(found)
            assertEquals(current, BackupManager.mergeImprovementNotes(current, ""))
            val merged = BackupManager.mergeImprovementNotes(current, "Idée ancienne")
            assertTrue(merged.contains(current))
            assertTrue(merged.contains("Idée ancienne"))
            assertEquals(merged, BackupManager.mergeImprovementNotes(merged, "Idée ancienne"))
        } finally {
            DeckData.saveImprovementNotes(context, originalNotes)
        }
    }
}
