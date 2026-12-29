package fr.deckandroid.app

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import android.media.session.MediaController
import android.service.notification.NotificationListenerService

/** Native third widget; existing Glance music/navigation widget classes remain untouched. */
class MediaNowWidgetReceiver : AppWidgetProvider() {
    override fun onEnabled(context: Context) = MediaNowWidget.refresh(context)
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) = MediaNowWidget.refresh(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        MediaNowWidget.refresh(context)
    override fun onDisabled(context: Context) { MediaWidgetListener.refreshIfConnected() }
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Intent.ACTION_CONFIGURATION_CHANGED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED)
            MediaNowWidget.refresh(context)
    }
}

internal object MediaNowWidget {
    private const val ACTION = "fr.deckandroid.app.MEDIA_WIDGET"
    private const val URI_HOST = "media-widget"

    private val playerIcons = mapOf(
        MediaPlayer.YOUTUBE to Triple(R.id.media_youtube, R.id.media_youtube_icon, R.drawable.media_icon_youtube),
        MediaPlayer.POCKET to Triple(R.id.media_pocket, R.id.media_pocket_icon, R.drawable.media_icon_pocket),
        MediaPlayer.AUDIBLE to Triple(R.id.media_audible, R.id.media_audible_icon, R.drawable.media_icon_audible)
    )

    fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context)
        .getAppWidgetIds(ComponentName(context, MediaNowWidgetReceiver::class.java))

    fun hasWidgets(context: Context) = ids(context).isNotEmpty()

    fun refresh(context: Context) {
        val app = context.applicationContext
        if (!hasWidgets(app)) { MediaWidgetListener.refreshIfConnected(); return }
        // Render immediately on placement/resize, then let the bound listener maintain progress.
        renderAll(app)
        if (!MediaWidgetListener.refreshIfConnected() && MediaWidgetSessions.accessGranted(app)) {
            runCatching { NotificationListenerService.requestRebind(MediaWidgetSessions.component(app)) }
        }
    }

    fun renderAll(context: Context, list: List<MediaController>? = null): MediaWidgetSnapshot? {
        val ids = ids(context)
        if (ids.isEmpty()) return null
        val snapshot = MediaWidgetSessions.buildSnapshot(context, list ?: MediaWidgetSessions.controllers(context))
        val manager = AppWidgetManager.getInstance(context)
        ids.forEach { id ->
            val options = manager.getAppWidgetOptions(id)
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 240)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 160)
            val compact = width < 220 || height < 174
            runCatching { manager.updateAppWidget(id, views(context, snapshot, compact, height >= 185)) }
        }
        return snapshot
    }

    internal fun intent(context: Context, action: String, playerPackage: String? = null): Intent =
        Intent(context, MediaWidgetActionActivity::class.java).apply {
            this.action = ACTION
            data = Uri.Builder().scheme("coccinelle").authority(URI_HOST).appendPath(action)
                .apply { playerPackage?.let { appendPath(it) } }.build()
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    internal fun decode(intent: Intent): Pair<String, String?>? {
        val uri = intent.data ?: return null
        if (intent.action != ACTION || uri.scheme != "coccinelle" || uri.authority != URI_HOST) return null
        val parts = uri.pathSegments
        if (parts.size !in 1..2) return null
        val action = parts[0]
        val pack = parts.getOrNull(1)
        return when (action) {
            "settings" -> (action to null).takeIf { pack == null }
            "app" -> (action to pack).takeIf {
                MediaPlayer.fromPackage(pack) != null || pack in setOf(MEDIA_HOME_PACKAGE, MEDIA_SHAZAM_PACKAGE)
            }
            "open", "back", "toggle", "next" -> (action to pack).takeIf { MediaPlayer.fromPackage(pack) != null }
            else -> null
        }
    }

    private fun pending(context: Context, action: String, pack: String? = null) =
        PendingIntent.getActivity(context, 0, intent(context, action, pack), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun installedIcon(context: Context, packageName: String): Bitmap? = runCatching {
        val icon = context.packageManager.getApplicationIcon(packageName)
        Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888).also { bitmap ->
            icon.setBounds(0, 0, bitmap.width, bitmap.height); icon.draw(Canvas(bitmap))
        }
    }.getOrNull()

    private fun putIcon(views: RemoteViews, context: Context, view: Int, packageName: String, fallback: Int) {
        val icon = installedIcon(context, packageName)
        if (icon == null) views.setImageViewResource(view, fallback) else views.setImageViewBitmap(view, icon)
    }

    private fun control(
        views: RemoteViews, context: Context, id: Int, action: String, packageName: String,
        operation: MediaOperation, fallbackIcon: Int, running: Boolean = false
    ) {
        val icon = when (operation) {
            MediaOperation.SEEK_BACK, MediaOperation.REWIND -> R.drawable.media_icon_rewind
            MediaOperation.SEEK_FORWARD, MediaOperation.FAST_FORWARD -> R.drawable.media_icon_forward
            MediaOperation.PREVIOUS -> R.drawable.media_icon_previous
            MediaOperation.NEXT -> R.drawable.media_icon_next
            MediaOperation.PAUSE -> R.drawable.media_icon_pause
            MediaOperation.TOGGLE -> if (running) R.drawable.media_icon_pause else R.drawable.media_icon_play
            MediaOperation.PLAY, MediaOperation.OPEN -> R.drawable.media_icon_play
            else -> fallbackIcon
        }
        val text = when (operation) {
            MediaOperation.SEEK_BACK -> "Reculer de 15 secondes"
            MediaOperation.SEEK_FORWARD -> "Avancer de 30 secondes"
            MediaOperation.REWIND -> "Reculer"
            MediaOperation.FAST_FORWARD -> "Avancer"
            MediaOperation.PREVIOUS -> "Précédent"
            MediaOperation.NEXT -> "Suivant"
            MediaOperation.PAUSE -> "Pause"
            MediaOperation.PLAY -> "Reprendre"
            MediaOperation.TOGGLE -> if (running) "Pause" else "Reprendre"
            MediaOperation.OPEN -> "Ouvrir le lecteur"
            else -> "Commande indisponible"
        }
        views.setImageViewResource(id, icon)
        views.setContentDescription(id, text)
        views.setBoolean(id, "setEnabled", operation != MediaOperation.NONE)
        views.setInt(id, "setImageAlpha", if (operation == MediaOperation.NONE) 86 else 255)
        // No transport event on a disabled control.
        views.setOnClickPendingIntent(id, if (operation != MediaOperation.NONE) pending(context, action, packageName) else null)
    }

    /** Testable RemoteViews builder, used with synthetic fixtures by the instrumented suite. */
    internal fun views(context: Context, snapshot: MediaWidgetSnapshot, compact: Boolean, spacious: Boolean = true): RemoteViews {
        val views = RemoteViews(context.packageName, if (compact) R.layout.media_widget_compact else R.layout.media_widget)
        val chosen = snapshot.player ?: MediaWidgetSessions.preferred(context) ?: MediaPlayer.YOUTUBE
        playerIcons.forEach { (player, triple) ->
            val (root, icon, fallback) = triple
            putIcon(views, context, icon, player.packageName, fallback)
            views.setOnClickPendingIntent(root, pending(context, "app", player.packageName))
            views.setContentDescription(root, "Ouvrir ${player.label}")
            views.setInt(root, "setBackgroundResource", if (snapshot.hasSession && snapshot.player == player) R.drawable.media_chip_selected else R.drawable.media_chip)
        }
        putIcon(views, context, R.id.media_home_icon, MEDIA_HOME_PACKAGE, R.drawable.media_icon_home)
        views.setOnClickPendingIntent(R.id.media_home, pending(context, "app", MEDIA_HOME_PACKAGE))
        views.setContentDescription(R.id.media_home, "Ouvrir Google Home")
        putIcon(views, context, R.id.media_shazam_icon, MEDIA_SHAZAM_PACKAGE, R.drawable.media_icon_shazam)
        views.setOnClickPendingIntent(R.id.media_shazam, pending(context, "app", MEDIA_SHAZAM_PACKAGE))
        views.setContentDescription(R.id.media_shazam, "Ouvrir Shazam")
        views.setTextViewText(R.id.media_title, snapshot.title)
        views.setTextViewText(R.id.media_subtitle, snapshot.subtitle)
        views.setTextViewText(R.id.media_detail, snapshot.detail)
        views.setViewVisibility(R.id.media_detail, if (compact || !spacious || snapshot.detail.isBlank()) View.GONE else View.VISIBLE)
        if (snapshot.cover != null) views.setImageViewBitmap(R.id.media_cover, snapshot.cover)
        else putIcon(views, context, R.id.media_cover, chosen.packageName, playerIcons.getValue(chosen).third)
        views.setOnClickPendingIntent(R.id.media_metadata, if (!snapshot.authorized) pending(context, "settings") else pending(context, "open", chosen.packageName))
        views.setContentDescription(R.id.media_metadata, if (!snapshot.authorized) "Autoriser le widget multimédia" else "Ouvrir ${chosen.label} : ${snapshot.title}")
        val playback = snapshot.playback
        val position = playback.positionAt(SystemClock.elapsedRealtime())
        val progress = if (position >= 0L && playback.duration > 0) ((position.toDouble() / playback.duration) * 1000).toInt().coerceIn(0, 1000) else 0
        views.setProgressBar(R.id.media_progress, 1000, progress, false)
        val known = snapshot.hasSession && position >= 0 && playback.duration > 0
        views.setViewVisibility(R.id.media_progress_row, if (known) View.VISIBLE else View.GONE)
        views.setTextViewText(R.id.media_elapsed, mediaClock(position))
        views.setTextViewText(R.id.media_duration, mediaClock(playback.duration))
        control(views, context, R.id.media_back, "back", chosen.packageName,
            playback.operation(MediaButton.BACK, chosen.spoken, snapshot.hasSession), if (chosen.spoken) R.drawable.media_icon_rewind else R.drawable.media_icon_previous)
        control(views, context, R.id.media_toggle, "toggle", chosen.packageName,
            playback.operation(MediaButton.TOGGLE, chosen.spoken, snapshot.hasSession), R.drawable.media_icon_play, playback.running)
        control(views, context, R.id.media_next, "next", chosen.packageName,
            playback.operation(MediaButton.NEXT, chosen.spoken, snapshot.hasSession), if (chosen.spoken) R.drawable.media_icon_forward else R.drawable.media_icon_next)
        // Without notification access, the central button takes the user to the explicit settings
        // flow instead of implying a background transport action.
        if (!snapshot.authorized) {
            views.setOnClickPendingIntent(R.id.media_toggle, pending(context, "settings"))
            views.setContentDescription(R.id.media_toggle, "Configurer le widget multimédia")
        }
        return views
    }
}

/** Explicit non-exported trampoline; only known app packages and named actions are accepted. */
class MediaWidgetActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val decoded = MediaNowWidget.decode(intent)
        if (decoded != null) {
            val (action, pack) = decoded
            val player = MediaPlayer.fromPackage(pack)
            val openSettings = { startActivity(Intent(this, MediaWidgetSettingsActivity::class.java)); true }
            val success = when (action) {
                "settings" -> openSettings()
                "app" -> if (player != null) MediaWidgetSessions.openPlayer(this, player)
                    else pack != null && MediaWidgetSessions.launchApp(this, pack)
                "open" -> if (player == null) false else MediaWidgetSessions.openPlayer(this, player)
                "toggle" -> when {
                    !MediaWidgetSessions.accessGranted(this) -> openSettings()
                    player == null -> false
                    MediaWidgetSessions.forPlayer(this, player)?.let { runCatching { MediaWidgetSessions.playback(it).state != android.media.session.PlaybackState.STATE_NONE }.getOrDefault(false) } != true -> MediaWidgetSessions.openPlayer(this, player)
                    else -> MediaWidgetSessions.control(this, player, MediaButton.TOGGLE)
                }
                "back" -> player != null && MediaWidgetSessions.control(this, player, MediaButton.BACK)
                "next" -> player != null && MediaWidgetSessions.control(this, player, MediaButton.NEXT)
                else -> false
            }
            if (!success) Toast.makeText(this, "Lecteur ou commande indisponible.", Toast.LENGTH_SHORT).show()
            MediaNowWidget.refresh(this)
        }
        finish()
    }
}
