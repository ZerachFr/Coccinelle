package fr.deckandroid.app

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.ParcelFileDescriptor
import java.io.File
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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
    @Test fun actualRemoteViewsInflateWithSyntheticMetadataAndSafeActions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.runOnMainSync {
            val cover=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888)
            val art=Canvas(cover)
            art.drawColor(Color.rgb(54,80,113))
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=Color.rgb(240,166,90)}
            art.drawCircle(54f,37f,25f,paint)
            paint.color=Color.rgb(27,37,75);art.drawRect(10f,53f,86f,76f,paint)
            val snapshot = MediaWidgetSnapshot(MediaPlayer.POCKET,"Épisode fictif","Auteur fictif","Chapitre 2",cover,
                MediaPlayback(PlaybackState.STATE_PAUSED,PlaybackState.ACTION_PLAY or PlaybackState.ACTION_SEEK_TO,
                    30_000L,120_000L,0L,0f),hasSession=true,authorized=true)
            listOf(false,true).forEach { compact ->
                val views = MediaNowWidget.views(context,snapshot,compact)
                val root = views.apply(context, FrameLayout(context))
                assertEquals("Épisode fictif",root.findViewById<TextView>(R.id.media_title).text.toString())
                assertEquals("Auteur fictif",root.findViewById<TextView>(R.id.media_subtitle).text.toString())
                assertEquals(if(compact) View.GONE else View.VISIBLE,root.findViewById<View>(R.id.media_detail).visibility)
                assertEquals(250,root.findViewById<ProgressBar>(R.id.media_progress).progress)
                assertEquals("Reculer de 15 secondes",root.findViewById<ImageButton>(R.id.media_back).contentDescription)
                assertEquals("Reprendre",root.findViewById<ImageButton>(R.id.media_toggle).contentDescription)
                assertEquals("Avancer de 30 secondes",root.findViewById<ImageButton>(R.id.media_next).contentDescription)
                val density=context.resources.displayMetrics.density
                val width=((if(compact) 180 else 280)*density).toInt()
                val height=((if(compact) 126 else 190)*density).toInt()
                root.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
                root.layout(0,0,width,height)
                val cell=root.findViewById<View>(R.id.media_metadata)
                val artView=root.findViewById<View>(R.id.media_cover)
                assertTrue("The cover fits the card even when resized",artView.height <= cell.height-cell.paddingTop-cell.paddingBottom+1)
                val image=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                root.draw(Canvas(image))
                val file=File(context.filesDir,"coccinelle-media-${if(compact) "compact" else "full"}.png")
                file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
                ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("run-as fr.deckandroid.app cat files/${file.name} > /data/local/tmp/${file.name}")).use { it.readBytes() }
                file.delete();image.recycle()
            }
            val empty = MediaNowWidget.views(context,MediaWidgetSnapshot(null,"Autoriser le widget"),false).apply(context,FrameLayout(context))
            assertEquals("Autoriser le widget",empty.findViewById<TextView>(R.id.media_title).text.toString())
            assertFalse(empty.findViewById<ImageButton>(R.id.media_back).isEnabled)
            assertFalse(empty.findViewById<ImageButton>(R.id.media_next).isEnabled)
            assertEquals("Configurer le widget multimédia",empty.findViewById<ImageButton>(R.id.media_toggle).contentDescription)
        }
        val open = MediaNowWidget.intent(context,"open",MediaPlayer.AUDIBLE.packageName)
        assertEquals("open" to MediaPlayer.AUDIBLE.packageName,MediaNowWidget.decode(open))
        assertEquals("app" to MEDIA_HOME_PACKAGE,MediaNowWidget.decode(MediaNowWidget.intent(context,"app",MEDIA_HOME_PACKAGE)))
        assertNull(MediaNowWidget.decode(MediaNowWidget.intent(context,"next","com.example.unlisted")))
        assertNull(MediaNowWidget.decode(MediaNowWidget.intent(context,"toggle",MEDIA_HOME_PACKAGE)))
        assertNull(MediaNowWidget.decode(Intent(open).setData(Uri.parse("https://example.com/"))))
    }

    /** Play an invented, silent session: commands go to its exact controller, not a global event. */
    @Test fun syntheticMediaSessionReceivesPauseAndSeek() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val paused = CountDownLatch(1)
        val seeked = CountDownLatch(1)
        var sought = -1L
        val session = MediaSession(context,"silent-widget-test")
        try {
            session.setCallback(object : MediaSession.Callback() {
                override fun onPause() { paused.countDown() }
                override fun onSeekTo(pos: Long) { sought = pos; seeked.countDown() }
            }, Handler(Looper.getMainLooper()))
            session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,"Épisode fictif")
                .putLong(MediaMetadata.METADATA_KEY_DURATION,120_000L).build())
            session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING,30_000L,1f,SystemClock.elapsedRealtime())
                .setActions(PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SEEK_TO).build())
            session.isActive=true
            val controller=MediaController(context,session.sessionToken)
            val state=MediaWidgetSessions.playback(controller)
            assertEquals(120_000L,state.duration)
            // The test-only local controller intentionally isn't eligible for the real widget.
            assertNull(MediaPlayer.fromPackage(controller.packageName))
            assertTrue(MediaWidgetSessions.sendOperation(controller,state.operation(MediaButton.TOGGLE,true),state,SystemClock.elapsedRealtime()))
            assertTrue(paused.await(3,TimeUnit.SECONDS))
            val now=state.updatedAt+500L
            val operation=state.operation(MediaButton.NEXT,true)
            assertTrue(MediaWidgetSessions.sendOperation(controller,operation,state,now))
            assertTrue(seeked.await(3,TimeUnit.SECONDS))
            // Android can extrapolate position when MediaController queries the session.
            // Compare against the actual snapshot used to dispatch, not the creation timestamp.
            assertEquals(state.seekTarget(operation,now),sought)
        } finally { session.release() }
    }
}
