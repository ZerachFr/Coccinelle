package fr.deckandroid.app

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetHost
import android.content.ComponentName
import android.os.SystemClock
import android.os.Build
import android.os.ParcelFileDescriptor
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.ByteArrayOutputStream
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
    @Test fun actualRemoteViewsInflateWithSelectedApplicationAndGlobalControls() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val previews = mutableMapOf<String, ByteArray>()
        instrumentation.runOnMainSync {
            listOf(false, true).forEach { compact ->
                val root = MediaNowWidget.views(context, -1, compact).apply(context, FrameLayout(context))
                assertEquals("YouTube Music", root.findViewById<TextView>(R.id.media_title).text.toString())
                assertEquals("Ouvrir l’application ↗", root.findViewById<TextView>(R.id.media_subtitle).text.toString())
                assertEquals("YouTube Music, sélectionné", root.findViewById<View>(R.id.media_youtube).contentDescription)
                assertEquals("Sélectionner Pocket Casts", root.findViewById<View>(R.id.media_pocket).contentDescription)
                assertEquals("Sélectionner Audible", root.findViewById<View>(R.id.media_audible).contentDescription)
                assertEquals("Sélectionner Google Home", root.findViewById<View>(R.id.media_home).contentDescription)
                assertEquals("Ouvrir Shazam", root.findViewById<View>(R.id.media_shazam).contentDescription)
                for(label in listOf(R.id.media_youtube_label,R.id.media_pocket_label,R.id.media_audible_label,R.id.media_home_label))
                    assertEquals(View.GONE,root.findViewById<View>(label).visibility)
                for(icon in listOf(R.id.media_youtube_icon,R.id.media_pocket_icon,R.id.media_audible_icon,R.id.media_home_icon))
                    assertEquals(View.VISIBLE,root.findViewById<View>(icon).visibility)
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
                assertTrue(root.findViewById<View>(R.id.media_card).height > 0)
                assertTrue(root.findViewById<View>(R.id.media_app_icon).height <= root.findViewById<View>(R.id.media_card).height)
                assertEquals(if(compact) "Touches : lecteur Android" else "Commandes : lecteur choisi par Android", root.findViewById<TextView>(R.id.media_routing_label).text.toString())
                assertTrue(root.findViewById<View>(R.id.media_routing_label).height > 0)
                assertTrue(root.findViewById<View>(R.id.media_card).isClickable)
                assertTrue(root.findViewById<View>(R.id.media_shazam).isClickable)
                assertTrue(root.findViewById<View>(R.id.media_shazam).height < root.findViewById<View>(R.id.media_card).height + 5)
                val darkConfig = Configuration(context.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
                }
                val dark = context.createConfigurationContext(darkConfig)
                val preview = MediaNowWidget.views(dark,-1,compact).apply(dark, FrameLayout(dark))
                preview.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                preview.layout(0,0,width,height)
                val bitmap = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                preview.draw(Canvas(bitmap))
                val bytes = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG,100,bytes)
                bitmap.recycle()
                previews[if (compact) "compact" else "full"] = bytes.toByteArray()
            }
        }
        if (Build.VERSION.SDK_INT >= 31) previews.forEach { (name,bytes) ->
            // Synthetic RemoteViews render only; stream through test shell to CI artifact directory.
            val fds = instrumentation.uiAutomation.executeShellCommandRw("sh -c 'cat > /data/local/tmp/coccinelle-media-$name.png'")
            ParcelFileDescriptor.AutoCloseOutputStream(fds[1]).use { it.write(bytes) }
            ParcelFileDescriptor.AutoCloseInputStream(fds[0]).use { it.readBytes() }
        }
        assertEquals("app" to MediaShortcut.AUDIBLE.packageName, MediaNowWidget.decode(MediaNowWidget.intent(context,"app",MediaShortcut.AUDIBLE.packageName)))
        assertEquals("app" to MEDIA_HOME_PACKAGE, MediaNowWidget.decode(MediaNowWidget.intent(context,"app",MEDIA_HOME_PACKAGE)))
        assertEquals("app" to MEDIA_SHAZAM_PACKAGE, MediaNowWidget.decode(MediaNowWidget.intent(context,"app",MEDIA_SHAZAM_PACKAGE)))
        assertEquals("toggle" to null, MediaNowWidget.decode(MediaNowWidget.intent(context,"toggle")))
        assertNull(MediaNowWidget.decode(MediaNowWidget.intent(context,"next","com.example.unlisted")))
        // Old scoped controls from full version must never unexpectedly send global buttons.
        assertNull(MediaNowWidget.decode(MediaNowWidget.intent(context,"toggle",MediaShortcut.YOUTUBE.packageName)))
        assertNull(MediaNowWidget.decode(MediaNowWidget.intent(context,"open",MediaShortcut.AUDIBLE.packageName)))
        assertNull(MediaNowWidget.decode(Intent(MediaNowWidget.intent(context,"toggle")).setData(Uri.parse("https://example.com/"))))
    }

    /** Bind two actual widgets in the isolated emulator host. Touch a pill via RemoteViews;
     * its immutable broadcast changes just one host id and never starts the action activity. */
    @Test fun widgetSelectionsAreIndependentAndPillsDoNotLaunchApps() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val host = AppWidgetHost(context, 74131)
        val manager = AppWidgetManager.getInstance(context)
        val provider = ComponentName(context, MediaNowWidgetReceiver::class.java)
        val first = host.allocateAppWidgetId()
        val second = host.allocateAppWidgetId()
        val monitor = instrument.addMonitor(MediaWidgetActionActivity::class.java.name, null, false)
        try {
            instrument.uiAutomation.adoptShellPermissionIdentity(android.Manifest.permission.BIND_APPWIDGET)
            try {
                assertTrue(manager.bindAppWidgetIdIfAllowed(first, provider))
                assertTrue(manager.bindAppWidgetIdIfAllowed(second, provider))
            } finally { instrument.uiAutomation.dropShellPermissionIdentity() }
            assertEquals(MediaShortcut.YOUTUBE, MediaNowWidget.selected(context, first))
            assertEquals(MediaShortcut.YOUTUBE, MediaNowWidget.selected(context, second))

            fun click(id: Int, viewId: Int, expected: MediaShortcut) {
                instrument.runOnMainSync {
                    val root = MediaNowWidget.views(context, id, false).apply(context, FrameLayout(context))
                    assertTrue(root.findViewById<View>(viewId).performClick())
                }
                val end = SystemClock.elapsedRealtime() + 5000
                while (MediaNowWidget.selected(context,id) != expected && SystemClock.elapsedRealtime() < end)
                    Thread.sleep(30)
                assertEquals(expected, MediaNowWidget.selected(context,id))
                instrument.waitForIdleSync()
                assertEquals(0, monitor.hits)
            }

            click(first, R.id.media_pocket, MediaShortcut.POCKET)
            assertEquals(MediaShortcut.YOUTUBE, MediaNowWidget.selected(context, second))
            click(second, R.id.media_audible, MediaShortcut.AUDIBLE)
            assertEquals(MediaShortcut.POCKET, MediaNowWidget.selected(context, first))
            MediaNowWidget.refresh(context)
            assertEquals("app" to MediaShortcut.POCKET.packageName, MediaNowWidget.decode(MediaNowWidget.cardIntent(context,first)))
            assertEquals("app" to MediaShortcut.AUDIBLE.packageName, MediaNowWidget.decode(MediaNowWidget.cardIntent(context,second)))
            click(first, R.id.media_home, MediaShortcut.HOME)
            assertEquals("app" to MEDIA_HOME_PACKAGE, MediaNowWidget.decode(MediaNowWidget.cardIntent(context,first)))
            instrument.runOnMainSync {
                val root = MediaNowWidget.views(context, first, false).apply(context,FrameLayout(context))
                assertEquals("Google Home", root.findViewById<TextView>(R.id.media_title).text.toString())
                assertEquals("Gérer les appareils ↗", root.findViewById<TextView>(R.id.media_subtitle).text.toString())
                assertEquals("Google Home, sélectionné", root.findViewById<View>(R.id.media_home).contentDescription)
                assertEquals("Ouvrir Google Home", root.findViewById<View>(R.id.media_card).contentDescription)
            }
            val selection = MediaNowWidget.selectionIntent(context, first, MediaShortcut.AUDIBLE)
            assertEquals(first to MediaShortcut.AUDIBLE, MediaNowWidget.decodeSelection(selection))
            assertNull(MediaNowWidget.decodeSelection(Intent(selection).setData(Uri.parse("coccinelle://media-widget/select/$first/com.shazam.android"))))
            assertFalse(MediaNowWidget.handleSelection(context,MediaNowWidget.selectionIntent(context, Int.MAX_VALUE, MediaShortcut.YOUTUBE)))
            assertEquals(MediaShortcut.HOME, MediaNowWidget.selected(context,first))
            assertEquals(MediaShortcut.AUDIBLE, MediaNowWidget.selected(context,second))
        } finally {
            instrument.removeMonitor(monitor)
            host.deleteAppWidgetId(first)
            host.deleteAppWidgetId(second)
            host.deleteHost()
            MediaNowWidget.forget(context, intArrayOf(first,second))
        }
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
