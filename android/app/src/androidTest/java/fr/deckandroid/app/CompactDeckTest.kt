package fr.deckandroid.app

import android.os.ParcelFileDescriptor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import java.io.File
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class CompactDeckTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun eightTilesUseScreenAndControlsRemainAccessible() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val original = ByteArrayOutputStream().also { BackupManager.export(context,it) }.toByteArray()
        fun screenshot(name: String) {
            // Synthetic emulator data only; the shell stores the screenshot for the CI artifact.
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("screencap -p /data/local/tmp/coccinelle-$name.png")).use { it.readBytes() }
        }
        fun checkGrid(mode: String) {
            val root = compose.onNodeWithTag("compact-deck-root").getUnclippedBoundsInRoot()
            val grid = compose.onNodeWithTag("deck-grid-$mode").getUnclippedBoundsInRoot()
            assertTrue("Grid should consume at least 80% of usable screen", (grid.bottom-grid.top).value > (root.bottom-root.top).value * .80f)
            (1..8).forEach { index ->
                val tile = compose.onNodeWithTag("$mode-slot-$index").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue("Touch area must be at least 48 dp", (tile.bottom-tile.top).value >= 48f && (tile.right-tile.left).value >= 48f)
            }
        }
        val covers = mutableListOf<File>()
        fun syntheticCover(i: Int): String {
            val bmp = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val hue = i * 45f
            paint.shader = LinearGradient(0f,0f,240f,240f,Color.HSVToColor(floatArrayOf(hue,.78f,.98f)),Color.HSVToColor(floatArrayOf((hue+130f)%360,.9f,.38f)),Shader.TileMode.CLAMP)
            canvas.drawRect(0f,0f,240f,240f,paint)
            paint.shader = null; paint.color = Color.argb(190,245,210,120)
            canvas.drawCircle(157f,64f,42f,paint); paint.color = Color.argb(160,20,45,95)
            canvas.drawRect(15f,130f,225f,195f,paint)
            val file = File.createTempFile("glass-test-", ".png", File(context.filesDir,"covers").apply { mkdirs() })
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }; bmp.recycle(); covers.add(file)
            return file.absolutePath
        }
        try {
            val names = listOf("Route Rock", "Électro", "B.O.", "Jazz", "Calme", "Pocket Casts", "Radio", "Local")
            val synthetic = (0..3).map { syntheticCover(it*2) }
            val items = names.mapIndexed { i,name -> Playlist("compact-$i",name,imagePath=synthetic[i%4]) }
            DeckData.savePlaylists(context,items); DeckData.saveMusicSlots(context,(1..8).map { MusicSlot(it,items[it-1].id) })
            val places = (1..8).map { Destination(id="compact-nav-$it",name="Destination $it",address="Adresse test $it",imagePath=synthetic[(it-1)%4]) }
            DeckData.saveDestinations(context,places); DeckData.saveNavSlots(context,(1..8).map { NavSlot(it,places[it-1].id) })
            DeckData.setLastPage(context,"music")
            ActivityScenario.launch(MainActivity::class.java).use {
                checkGrid("music"); screenshot("music")
                compose.onNodeWithTag("mode-navigation").performClick(); compose.waitForIdle()
                checkGrid("nav"); screenshot("navigation")
                compose.onNodeWithTag("open-settings").performClick()
                compose.onNodeWithText("Sauvegarder").assertIsDisplayed()
                compose.onNodeWithText("Restaurer").assertIsDisplayed()
                compose.onNodeWithText("Carnet d’améliorations").performClick()
                compose.onNodeWithTag("improvement-notebook-text").assertIsDisplayed()
            }
        } finally { BackupManager.restore(context, ByteArrayInputStream(original)); covers.forEach { it.delete() } }
    }
}
