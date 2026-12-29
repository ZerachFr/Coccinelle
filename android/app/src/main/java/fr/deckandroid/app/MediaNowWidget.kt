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
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.widget.RemoteViews
import android.widget.Toast

/** Lightweight widget. Existing Glance music/navigation widget classes remain untouched. */
class MediaNowWidgetReceiver : AppWidgetProvider() {
    override fun onEnabled(context: Context) = MediaNowWidget.refresh(context)
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) = MediaNowWidget.refresh(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        MediaNowWidget.refresh(context)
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

    fun refresh(context: Context) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        val ids = manager.getAppWidgetIds(ComponentName(app, MediaNowWidgetReceiver::class.java))
        ids.forEach { id ->
            val options = manager.getAppWidgetOptions(id)
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 240)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 160)
            val compact = width < 220 || height < 174
            runCatching { manager.updateAppWidget(id, views(app, compact)) }
        }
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
            "app" -> (action to pack).takeIf { isMediaShortcut(pack) }
            // Do not honor old package-scoped pending intents as global commands.
            "back", "toggle", "next" -> (action to null).takeIf { pack == null }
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

    /** Testable static RemoteViews builder. No current source or playback state is implied. */
    internal fun views(context: Context, compact: Boolean): RemoteViews {
        val views = RemoteViews(context.packageName, if (compact) R.layout.media_widget_compact else R.layout.media_widget)
        playerIcons.forEach { (player, triple) ->
            val (root, icon, fallback) = triple
            putIcon(views, context, icon, player.packageName, fallback)
            views.setOnClickPendingIntent(root, pending(context, "app", player.packageName))
            views.setContentDescription(root, "Ouvrir ${player.label}")
        }
        putIcon(views, context, R.id.media_home_icon, MEDIA_HOME_PACKAGE, R.drawable.media_icon_home)
        views.setOnClickPendingIntent(R.id.media_home, pending(context, "app", MEDIA_HOME_PACKAGE))
        views.setContentDescription(R.id.media_home, "Ouvrir Google Home")
        putIcon(views, context, R.id.media_shazam_icon, MEDIA_SHAZAM_PACKAGE, R.drawable.media_icon_shazam)
        views.setOnClickPendingIntent(R.id.media_shazam, pending(context, "app", MEDIA_SHAZAM_PACKAGE))
        views.setContentDescription(R.id.media_shazam, "Ouvrir Shazam")
        views.setOnClickPendingIntent(R.id.media_help, pending(context, "settings"))
        views.setContentDescription(R.id.media_help, "Commandes globales Android. Ouvrir les explications du widget.")
        views.setOnClickPendingIntent(R.id.media_back, pending(context, "back"))
        views.setOnClickPendingIntent(R.id.media_toggle, pending(context, "toggle"))
        views.setOnClickPendingIntent(R.id.media_next, pending(context, "next"))
        return views
    }

    fun launchApp(context: Context, packageName: String): Boolean {
        if (!isMediaShortcut(packageName)) return false
        return runCatching {
            val launch = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    /** Public Android media-key API. A successful dispatch is not confirmation of playback. */
    internal fun dispatch(action: String, send: (KeyEvent) -> Unit): Boolean {
        val key = mediaKeyCode(action) ?: return false
        return runCatching {
            send(KeyEvent(KeyEvent.ACTION_DOWN, key))
            send(KeyEvent(KeyEvent.ACTION_UP, key))
            true
        }.getOrDefault(false)
    }

    fun control(context: Context, action: String): Boolean {
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        return dispatch(action, audio::dispatchMediaKeyEvent)
    }
}

/** Non-exported trampoline, accepting only known app packages and named generic controls. */
class MediaWidgetActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val decoded = MediaNowWidget.decode(intent)
        if (decoded != null) {
            val (action, pack) = decoded
            val success = when (action) {
                "settings" -> { startActivity(Intent(this, MediaWidgetSettingsActivity::class.java)); true }
                "app" -> pack != null && MediaNowWidget.launchApp(this, pack)
                "toggle", "back", "next" -> MediaNowWidget.control(this, action)
                else -> false
            }
            if (!success) Toast.makeText(this, "Application ou commande indisponible.", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
