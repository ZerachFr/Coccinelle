package fr.deckandroid.app

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaNowWidgetTest {
    @Test fun widgetRegistersFourByThreeAndKeepsExistingWidgets() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val providers = AppWidgetManager.getInstance(context).getInstalledProvidersForPackage(context.packageName, android.os.Process.myUserHandle())
        val names = providers.map { it.provider.className }
        assertTrue(names.contains(DeckWidgetReceiver::class.java.name))
        assertTrue(names.contains(NavWidgetReceiver::class.java.name))
        val media = providers.first { it.provider.className == MediaNowWidgetReceiver::class.java.name }
        assertEquals(4, media.targetCellWidth)
        assertEquals(3, media.targetCellHeight)
        assertEquals(R.layout.media_widget, media.initialLayout)
    }
    @Test fun signedApplicationManifestHasNoSensitiveListenerOrPermissions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SERVICES or PackageManager.GET_PERMISSIONS)
        val restricted = setOf("android.permission.BIND_NOTIFICATION_LISTENER_SERVICE", "android.permission.BIND_ACCESSIBILITY_SERVICE",
            "android.permission.READ_SMS", "android.permission.RECEIVE_SMS", "android.permission.RECORD_AUDIO",
            "android.permission.MEDIA_CONTENT_CONTROL")
        assertTrue(info.requestedPermissions.orEmpty().none { it in restricted })
        assertTrue(info.services.orEmpty().none { it.permission in restricted || it.name.contains("MediaWidgetListener") })
    }
    @Test fun actualRemoteViewsInflateWithHonestStaticLabelsAndFiveShortcuts() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.runOnMainSync {
            listOf(false, true).forEach { compact ->
                val root = MediaNowWidget.views(context, compact).apply(context, FrameLayout(context))
                assertEquals("Commandes Android", root.findViewById<TextView>(R.id.media_title).text.toString())
                assertEquals("Lecteur choisi par Android", root.findViewById<TextView>(R.id.media_subtitle).text.toString())
                assertEquals("Ouvrir YouTube Music", root.findViewById<View>(R.id.media_youtube).contentDescription)
                assertEquals("Ouvrir Pocket Casts", root.findViewById<View>(R.id.media_pocket).contentDescription)
                assertEquals("Ouvrir Audible", root.findViewById<View>(R.id.media_audible).contentDescription)
                assertEquals("Ouvrir Google Home", root.findViewById<View>(R.id.media_home).contentDescription)
                assertEquals("Ouvrir Shazam", root.findViewById<View>(R.id.media_shazam).contentDescription)
                assertEquals("Précédent (lecteur choisi par Android)", root.findViewById<ImageButton>(R.id.media_back).contentDescription)
                assertEquals("Lecture / pause (lecteur choisi par Android)", root.findViewById<ImageButton>(R.id.media_toggle).contentDescription)
                assertEquals("Suivant (lecteur choisi par Android)", root.findViewById<ImageButton>(R.id.media_next).contentDescription)
                assertTrue(root.findViewById<View>(R.id.media_back).isClickable)
                assertTrue(root.findViewById<View>(R.id.media_toggle).isClickable)
                assertTrue(root.findViewById<View>(R.id.media_next).isClickable)
                val density = context.resources.displayMetrics.density
                val width = ((if(compact) 180 else 280) * density).toInt()
                val height = ((if(compact) 126 else 190) * density).toInt()
                root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                root.layout(0,0,width,height)
                assertTrue(root.findViewById<View>(R.id.media_help).height > 0)
            }
        }
        assertEquals("app" to MediaPlayer.AUDIBLE.packageName, MediaNowWidget.decode(MediaNowWidget.intent(context,"app",MediaPlayer.AUDIBLE.packageName)))
        assertEquals("app" to MEDIA_HOME_PACKAGE, MediaNowWidget.decode(MediaNowWidget.intent(context,"app",MEDIA_HOME_PACKAGE)))
        assertEquals("app" to MEDIA_SHAZAM_PACKAGE, MediaNowWidget.decode(MediaNowWidget.intent(context,"app",MEDIA_SHAZAM_PACKAGE)))
        assertEquals("toggle" to null, MediaNowWidget.decode(MediaNowWidget.intent(context,"toggle")))
        assertNull(MediaNowWidget.decode(MediaNowWidget.intent(context,"next","com.example.unlisted")))
        // Old scoped controls from full version must never unexpectedly send global buttons.
        assertNull(MediaNowWidget.decode(MediaNowWidget.intent(context,"toggle",MediaPlayer.YOUTUBE.packageName)))
        assertNull(MediaNowWidget.decode(MediaNowWidget.intent(context,"open",MediaPlayer.AUDIBLE.packageName)))
        assertNull(MediaNowWidget.decode(Intent(MediaNowWidget.intent(context,"toggle")).setData(Uri.parse("https://example.com/"))))
    }

    /** Exercise exact Android KeyEvent sequence without controlling any existing player or playing music. */
    @Test fun genericControlDispatchesSingleDownUpPairAndRejectsOtherCommands() {
        for ((action,key) in listOf("back" to KeyEvent.KEYCODE_MEDIA_PREVIOUS, "toggle" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "next" to KeyEvent.KEYCODE_MEDIA_NEXT)) {
            val events = mutableListOf<KeyEvent>()
            assertTrue(MediaNowWidget.dispatch(action) { events.add(it) })
            assertEquals(listOf(KeyEvent.ACTION_DOWN,KeyEvent.ACTION_UP), events.map {it.action})
            assertEquals(listOf(key,key), events.map {it.keyCode})
        }
        val events = mutableListOf<KeyEvent>()
        assertFalse(MediaNowWidget.dispatch("seek") { events.add(it) })
        assertTrue(events.isEmpty())
    }
}
