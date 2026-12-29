package fr.deckandroid.app

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import androidx.core.app.NotificationManagerCompat

internal data class MediaWidgetSnapshot(
    val player: MediaPlayer?,
    val title: String,
    val subtitle: String = "",
    val detail: String = "",
    val cover: Bitmap? = null,
    val playback: MediaPlayback = MediaPlayback(),
    val hasSession: Boolean = false,
    val authorized: Boolean = false
)

internal object MediaWidgetSessions {
    private const val PREFS = "media_widget_options"
    private const val PREF_PLAYER = "preferred_player"

    fun component(context: Context) = ComponentName(context, MediaWidgetListener::class.java)
    fun accessGranted(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            context.getSystemService(NotificationManager::class.java)?.isNotificationListenerAccessGranted(component(context)) == true
        } else {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        }
    }.getOrDefault(false)

    fun preferred(context: Context): MediaPlayer? =
        MediaPlayer.fromPackage(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PREF_PLAYER, null))

    fun select(context: Context, player: MediaPlayer) {
        // Only a package preference is persisted, never media metadata, tokens or notifications.
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(PREF_PLAYER, player.packageName).apply()
    }

    /** Do not examine the metadata or playback state of a single non-allowlisted controller. */
    fun controllers(context: Context): List<MediaController> {
        if (!accessGranted(context)) return emptyList()
        return runCatching {
            context.getSystemService(MediaSessionManager::class.java)?.getActiveSessions(component(context)).orEmpty()
                .filter { MediaPlayer.fromPackage(it.packageName) != null }
        }.getOrDefault(emptyList())
    }

    fun playback(controller: MediaController): MediaPlayback {
        val state = controller.playbackState
        val duration = controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: -1
        return MediaPlayback(state?.state ?: PlaybackState.STATE_NONE, state?.actions ?: 0L,
            state?.position ?: PlaybackState.PLAYBACK_POSITION_UNKNOWN, duration,
            state?.lastPositionUpdateTime ?: 0L, state?.playbackSpeed ?: 0f)
    }

    fun choose(context: Context, list: List<MediaController> = controllers(context)): MediaController? {
        val allowed = list.mapNotNull { c -> MediaPlayer.fromPackage(c.packageName)?.let { it to c } }
        val candidates = allowed.map { (player, c) ->
            val state = runCatching { c.playbackState }.getOrNull()
            MediaCandidate(player, state?.state in setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING,
                PlaybackState.STATE_CONNECTING, PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING),
                state != null && state.state != PlaybackState.STATE_ERROR && (state.state != PlaybackState.STATE_NONE || state.actions != 0L))
        }
        return chooseMedia(candidates, preferred(context))?.let { allowed[it].second }
    }

    fun forPlayer(context: Context, player: MediaPlayer): MediaController? {
        val matches = controllers(context).filter { it.packageName == player.packageName }
        return matches.firstOrNull { runCatching { playback(it).running }.getOrDefault(false) } ?: matches.firstOrNull()
    }

    private fun clean(value: CharSequence?): String = value?.toString()?.take(500)?.replace(Regex("[\\p{Cntrl}]+"), " ")
        ?.replace(Regex("\\s+"), " ")?.trim()?.take(180).orEmpty()

    private fun smallBitmap(bitmap: Bitmap?): Bitmap? = runCatching {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return@runCatching null
        val ratio = minOf(1f, 160f / maxOf(bitmap.width, bitmap.height))
        val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        // Bounded copy in software, no URI reads or downloads.
        val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
        if (scaled.config == Bitmap.Config.HARDWARE) scaled.copy(Bitmap.Config.ARGB_8888, false) else scaled
    }.getOrNull()

    fun buildSnapshot(context: Context, list: List<MediaController> = controllers(context)): MediaWidgetSnapshot {
        val authorized = accessGranted(context)
        if (!authorized) return MediaWidgetSnapshot(null, "Autoriser le widget", "Accès multimédia local", authorized = false)
        val chosen = choose(context, list)
        val player = MediaPlayer.fromPackage(chosen?.packageName)
        if (chosen == null || player == null) return MediaWidgetSnapshot(preferred(context), "Aucun média en cours",
            "Choisis un lecteur ci-dessus", authorized = true)
        // Session name, artwork and commands are read only after the package has been matched.
        return runCatching {
            val m = chosen.metadata
            val desc = m?.description
            val title = listOf(desc?.title, m?.getText(MediaMetadata.METADATA_KEY_TITLE),
                m?.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)).map(::clean).firstOrNull { it.isNotEmpty() } ?: player.label
            val secondary = listOf(m?.getText(MediaMetadata.METADATA_KEY_ARTIST),
                m?.getText(MediaMetadata.METADATA_KEY_AUTHOR), desc?.subtitle,
                m?.getText(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).map(::clean).firstOrNull { it.isNotEmpty() && it != title }.orEmpty()
            val more = listOf(desc?.subtitle, desc?.description, m?.getText(MediaMetadata.METADATA_KEY_ALBUM))
                .map(::clean).firstOrNull { it.isNotEmpty() && it != title && it != secondary }.orEmpty()
            val bitmap = smallBitmap(desc?.iconBitmap ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART))
            MediaWidgetSnapshot(player, title, secondary.ifBlank { player.label }, more, bitmap,
                playback(chosen), hasSession = true, authorized = true)
        }.getOrElse { MediaWidgetSnapshot(player, "Média indisponible", player.label, authorized = true) }
    }

    fun sessionActivity(controller: MediaController?, player: MediaPlayer) =
        runCatching { controller?.takeIf { it.packageName == player.packageName }?.sessionActivity
            ?.takeIf { it.creatorPackage == player.packageName } }.getOrNull()

    /** All production call sites obtain the controller from forPlayer(), never global media keys. */
    fun control(context: Context, player: MediaPlayer, button: MediaButton): Boolean {
        val c = forPlayer(context, player) ?: return false
        if (c.packageName != player.packageName) return false
        return runCatching {
            val state = playback(c)
            sendOperation(c, state.operation(button, player.spoken), state, SystemClock.elapsedRealtime())
        }.getOrDefault(false)
    }

    /**
     * Executes a pre-authorized operation against this exact controller, used by the above
     * allowlisted production path and by a synthetic instrumented MediaSession test.
     */
    internal fun sendOperation(c: MediaController, op: MediaOperation, state: MediaPlayback, now: Long): Boolean {
        val transport = c.transportControls
        when (op) {
            MediaOperation.PREVIOUS -> transport.skipToPrevious()
            MediaOperation.NEXT -> transport.skipToNext()
            MediaOperation.PLAY -> transport.play()
            MediaOperation.PAUSE -> transport.pause()
            MediaOperation.REWIND -> transport.rewind()
            MediaOperation.FAST_FORWARD -> transport.fastForward()
            MediaOperation.SEEK_BACK, MediaOperation.SEEK_FORWARD -> transport.seekTo(state.seekTarget(op, now) ?: return false)
            MediaOperation.TOGGLE -> {
                val accepted = c.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                c.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                return accepted
            }
            else -> return false
        }
        return true
    }

    /** Installed-app launcher only; no invented deep links or recording. */
    fun launchApp(context: Context, packageName: String): Boolean {
        if (MediaPlayer.fromPackage(packageName) == null && packageName !in setOf(MEDIA_HOME_PACKAGE, MEDIA_SHAZAM_PACKAGE)) return false
        return runCatching {
            val launch = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    fun openPlayer(context: Context, player: MediaPlayer): Boolean {
        select(context, player)
        val activity = sessionActivity(forPlayer(context, player), player)
        if (activity != null && runCatching { activity.send() }.isSuccess) return true
        return launchApp(context, player.packageName)
    }
}

/**
 * Android's enabled notification-listener component grants MediaSessionManager access.
 * No notification callbacks are overridden, no Notification or StatusBarNotification
 * payload is read, and getActiveNotifications() is never called.
 */
class MediaWidgetListener : NotificationListenerService() {
    private val handler = Handler(Looper.getMainLooper())
    private var subscribed = false
    private var connected = false
    private val callbacks = mutableMapOf<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private val activeListener = MediaSessionManager.OnActiveSessionsChangedListener { refreshSessions() }
    private val refreshRunnable = Runnable { refreshSessions() }
    private val progressRunnable = Runnable { refreshSessions() }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true; active = this
        refreshSessions()
    }

    private fun stopObservers() {
        handler.removeCallbacks(refreshRunnable)
        handler.removeCallbacks(progressRunnable)
        if (subscribed) runCatching {
            getSystemService(MediaSessionManager::class.java)?.removeOnActiveSessionsChangedListener(activeListener)
        }
        subscribed = false
        callbacks.values.forEach { (c, cb) -> runCatching { c.unregisterCallback(cb) } }
        callbacks.clear()
    }

    private fun scheduleRefresh() {
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, 120)
    }

    fun refreshSessions() {
        if (!connected) return
        if (!MediaNowWidget.hasWidgets(this) || !MediaWidgetSessions.accessGranted(this)) {
            stopObservers()
            if (MediaNowWidget.hasWidgets(this)) MediaNowWidget.renderAll(this, emptyList())
            return
        }
        if (!subscribed) subscribed = runCatching {
            requireNotNull(getSystemService(MediaSessionManager::class.java)).addOnActiveSessionsChangedListener(activeListener,
                MediaWidgetSessions.component(this), handler)
            true
        }.getOrDefault(false)
        val list = MediaWidgetSessions.controllers(this)
        val keep = list.map { it.sessionToken }.toSet()
        callbacks.keys.filter { it !in keep }.forEach { token ->
            callbacks.remove(token)?.let { (c, cb) -> runCatching { c.unregisterCallback(cb) } }
        }
        list.forEach { c ->
            val token = c.sessionToken
            if (token !in callbacks) {
                val cb = object : MediaController.Callback() {
                    override fun onMetadataChanged(metadata: MediaMetadata?) = scheduleRefresh()
                    override fun onPlaybackStateChanged(state: PlaybackState?) = scheduleRefresh()
                    override fun onSessionDestroyed() = scheduleRefresh()
                }
                runCatching { c.registerCallback(cb, handler); callbacks[token] = c to cb }
            }
        }
        val snapshot = MediaNowWidget.renderAll(this, list)
        handler.removeCallbacks(progressRunnable)
        // No wake lock, alarm or service started by Coccinelle; only best-effort refresh while
        // Android has already bound the listener and an actual widget + running session exist.
        if (snapshot?.playback?.running == true && snapshot.playback.duration > 0)
            handler.postDelayed(progressRunnable, 15_000)
    }

    override fun onListenerDisconnected() {
        connected = false; if (active === this) active = null
        stopObservers()
        MediaNowWidget.renderAll(this, emptyList())
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        connected = false; if (active === this) active = null
        stopObservers(); MediaNowWidget.renderAll(this, emptyList()); super.onDestroy()
    }

    companion object {
        @Volatile private var active: MediaWidgetListener? = null
        fun refreshIfConnected(): Boolean {
            val service = active ?: return false
            service.scheduleRefresh()
            return true
        }
    }
}
