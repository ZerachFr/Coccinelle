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
    override fun onDeleted(context: Context, appWidgetIds: IntArray) = MediaNowWidget.forget(context, appWidgetIds)
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == MediaNowWidget.ACTION_SELECT) {
            MediaNowWidget.handleSelection(context, intent)
            return
        }
        super.onReceive(context, intent)
        if (intent.action == Intent.ACTION_CONFIGURATION_CHANGED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED)
            MediaNowWidget.refresh(context)
    }
}

internal object MediaNowWidget {
    private const val ACTION = "fr.deckandroid.app.MEDIA_WIDGET"
    private const val URI_HOST = "media-widget"
    internal const val ACTION_SELECT = "fr.deckandroid.app.MEDIA_WIDGET_SELECT"
    private const val PREFS = "media_widget_selection_v1"

    private val playerIcons = mapOf(
        MediaShortcut.YOUTUBE to Triple(R.id.media_youtube, R.id.media_youtube_icon, R.drawable.media_icon_youtube),
        MediaShortcut.POCKET to Triple(R.id.media_pocket, R.id.media_pocket_icon, R.drawable.media_icon_pocket),
        MediaShortcut.AUDIBLE to Triple(R.id.media_audible, R.id.media_audible_icon, R.drawable.media_icon_audible),
        MediaShortcut.HOME to Triple(R.id.media_home, R.id.media_home_icon, R.drawable.media_icon_home)
    )

    private val playerLabels = mapOf(MediaShortcut.YOUTUBE to R.id.media_youtube_label, MediaShortcut.POCKET to R.id.media_pocket_label,
        MediaShortcut.AUDIBLE to R.id.media_audible_label, MediaShortcut.HOME to R.id.media_home_label)

    private fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context)
        .getAppWidgetIds(ComponentName(context, MediaNowWidgetReceiver::class.java))

    internal fun selected(context: Context, id: Int): MediaShortcut =
        MediaShortcut.fromPackage(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(id.toString(), null))
            ?: MediaShortcut.YOUTUBE

    internal fun forget(context: Context, ids: IntArray) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        ids.forEach { edit.remove(it.toString()) }
        edit.apply()
    }

    /** Explicit private receiver. Widget id is part of the immutable PendingIntent identity. */
    internal fun selectionIntent(context: Context, id: Int, shortcut: MediaShortcut): Intent =
        Intent(context, MediaNowWidgetReceiver::class.java).apply {
            action = ACTION_SELECT
            data = Uri.Builder().scheme("coccinelle").authority(URI_HOST).appendPath("select")
                .appendPath(id.toString()).appendPath(shortcut.packageName).build()
        }

    internal fun decodeSelection(intent: Intent): Pair<Int, MediaShortcut>? {
        val uri = intent.data ?: return null
        if (intent.action != ACTION_SELECT || uri.scheme != "coccinelle" || uri.authority != URI_HOST) return null
        val parts = uri.pathSegments
        if (parts.size != 3 || parts[0] != "select") return null
        val id = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
        val shortcut = MediaShortcut.fromPackage(parts[2]) ?: return null
        return id to shortcut
    }

    internal fun handleSelection(context: Context, intent: Intent): Boolean {
        val (id, shortcut) = decodeSelection(intent) ?: return false
        if (!ids(context).contains(id)) return false
        // Changes are visible immediately and durable. No activity launch or media action.
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(id.toString(), shortcut.packageName).apply()
        refreshId(context, id)
        return true
    }

    fun refresh(context: Context) {
        val app = context.applicationContext
        ids(app).forEach { refreshId(app, it) }
    }

    private fun refreshId(context: Context, id: Int) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        val options = manager.getAppWidgetOptions(id)
        val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 240)
        val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 160)
        val compact = width < 220 || height < 180
        runCatching { manager.updateAppWidget(id, views(app, id, compact)) }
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

    internal fun cardIntent(context: Context, id: Int): Intent = intent(context, "app", selected(context, id).packageName)

    /** Testable RemoteViews builder. Selected app is a shortcut, never an active-media indicator. */
    internal fun views(context: Context, id: Int, compact: Boolean): RemoteViews {
        val views = RemoteViews(context.packageName, if (compact) R.layout.media_widget_compact else R.layout.media_widget)
        val selected = selected(context, id)
        playerIcons.forEach { (shortcut, triple) ->
            val (root, icon, fallback) = triple
            putIcon(views, context, icon, shortcut.packageName, fallback)
            val chosen = selected == shortcut
            views.setInt(root, "setBackgroundResource", if (chosen) R.drawable.media_chip_selected else R.drawable.media_chip)
            views.setTextColor(playerLabels.getValue(shortcut), context.getColor(if (chosen) R.color.media_accent else R.color.media_text))
            val choose = PendingIntent.getBroadcast(context, 0, selectionIntent(context, id, shortcut),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            views.setOnClickPendingIntent(root, choose)
            views.setContentDescription(root, if (chosen) "${shortcut.label}, sélectionné" else "Sélectionner ${shortcut.label}")
        }
        putIcon(views, context, R.id.media_app_icon, selected.packageName, playerIcons.getValue(selected).third)
        views.setTextViewText(R.id.media_title, selected.label)
        views.setTextViewText(R.id.media_subtitle, if (selected == MediaShortcut.HOME) "Gérer les appareils ↗" else "Ouvrir l’application ↗")
        views.setContentDescription(R.id.media_card, "Ouvrir ${selected.label}")
        val card = PendingIntent.getActivity(context, 0, cardIntent(context, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        views.setOnClickPendingIntent(R.id.media_card, card)
        putIcon(views, context, R.id.media_shazam_icon, MEDIA_SHAZAM_PACKAGE, R.drawable.media_icon_shazam)
        views.setOnClickPendingIntent(R.id.media_shazam, pending(context, "app", MEDIA_SHAZAM_PACKAGE))
        views.setContentDescription(R.id.media_shazam, "Ouvrir Shazam")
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
