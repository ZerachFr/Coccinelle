package fr.deckandroid.app

import android.content.Context
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.widget.Toast

private const val POCKET_CASTS_PACKAGE = "au.com.shiftyjelly.pocketcasts"
private const val AUDIBLE_PACKAGE = "com.audible.application"

internal fun isAudibleUrl(raw: String): Boolean = runCatching {
    val uri = Uri.parse(raw.trim())
    val host = uri.host.orEmpty().lowercase()
    uri.scheme.equals("https", ignoreCase = true) && uri.userInfo.isNullOrBlank() &&
        uri.port in setOf(-1, 443) &&
        listOf("audible.fr", "audible.com", "audible.co.uk", "audible.de", "audible.ca")
            .any { host == it || host.endsWith(".$it") }
}.getOrDefault(false)

private val tuneInPackages = listOf("tunein.player", "radiotime.player")
internal fun tuneInStationUrl(raw: String): String? = runCatching {
    val uri = Uri.parse(raw.trim())
    val host = uri.host.orEmpty().lowercase()
    val scheme = uri.scheme.orEmpty().lowercase()
    val allowedStation = (host == "tunein.com" || host == "www.tunein.com") && uri.path.orEmpty().startsWith("/radio/")
    val shortLink = host == "tun.in" && uri.path.orEmpty().length > 1
    if (scheme !in setOf("http", "https") || !uri.userInfo.isNullOrBlank() || uri.port !in setOf(-1, if (scheme == "https") 443 else 80) || !(allowedStation || shortLink)) null
    else uri.buildUpon().scheme("https").encodedAuthority(host).build().toString()
}.getOrNull()

internal fun tuneInIntent(context: Context, raw: String): Intent? {
    val url = tuneInStationUrl(raw) ?: return null
    val web = externalWebIntent(url)
    return tuneInPackages.firstNotNullOfOrNull { pack -> Intent(web).setPackage(pack).takeIf { it.resolveActivity(context.packageManager) != null } } ?: web
}

internal fun externalWebIntent(raw: String): Intent =
    Intent(Intent.ACTION_VIEW, Uri.parse(raw)).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

internal fun pocketCastsResumeIntent(): Intent = Intent("au.com.shiftyjelly.pocketcasts.action.PLAY").setPackage(POCKET_CASTS_PACKAGE)

/** Pocket Casts documents this package-scoped broadcast; opening first allows Android 15+ audio focus. */
private fun requestPocketCastsResume(context: Context) {
    val app = context.applicationContext
    val command = pocketCastsResumeIntent()
    val supported = runCatching { app.packageManager.queryBroadcastReceivers(command, 0).any { info ->
        val receiver = info.activityInfo
        receiver.exported && receiver.enabled && (receiver.permission == null || app.checkSelfPermission(receiver.permission) == PackageManager.PERMISSION_GRANTED)
    } }.getOrDefault(false)
    if (!supported) {
        Toast.makeText(app, "Pocket Casts est ouvert. La reprise automatique n’est pas disponible sur cette version.", Toast.LENGTH_LONG).show()
        return
    }
    Handler(Looper.getMainLooper()).postDelayed({
        runCatching { app.sendBroadcast(command) }.onFailure {
            Toast.makeText(app, "Pocket Casts est ouvert : reprends la lecture dans l’application.", Toast.LENGTH_LONG).show()
        }
    }, 750L)
}

/**
 * Both the deck and widgets share the same routing. Pocket Casts uses its documented targeted
 * resume command; Audible only opens a screen it declares it can handle.
 */
internal fun audioShortcutIntent(context: Context, item: Playlist): Intent? = when (item.audioType) {
    "pocketcasts" -> context.packageManager.getLaunchIntentForPackage(POCKET_CASTS_PACKAGE)
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    "audible" -> {
        if (item.externalUrl.isNotBlank()) {
            if (!isAudibleUrl(item.externalUrl)) null else {
                val browserOrApp = externalWebIntent(item.externalUrl.trim())
                val audibleOnly = Intent(browserOrApp).setPackage(AUDIBLE_PACKAGE)
                if (audibleOnly.resolveActivity(context.packageManager) != null) audibleOnly else browserOrApp
            }
        } else context.packageManager.getLaunchIntentForPackage(AUDIBLE_PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    "local", "local_playlist" -> preferredLocalAudioIntent(context, item)
    "tunein" -> tuneInIntent(context, item.externalUrl)
    "youtube" -> externalWebIntent(playlistUrl(item))
    else -> null
}

internal fun launchAudioShortcut(context: Context, item: Playlist, allowSessionProbe: Boolean = true) {
    YoutubeShuffleExperiment.cancel()
    if (YoutubeShuffleExperiment.launchIfEnabled(context, item, allowSessionProbe) { launchAudioShortcutNormally(context, item) }) return
    launchAudioShortcutNormally(context, item)
}

private fun launchAudioShortcutNormally(context: Context, item: Playlist) {
    if (item.audioType in setOf("local", "local_playlist")) { launchLocalAudio(context, item); return }
    val intent = runCatching { audioShortcutIntent(context, item) }.getOrNull()
    if (intent == null) {
        val message = when (item.audioType) {
            "pocketcasts" -> "Pocket Casts n'est pas installé."
            "audible" -> "Audible ou le lien de ce livre n'est pas disponible."
            "local" -> "Fichier audio introuvable ou inaccessible."
            "tunein" -> "Lien de station TuneIn invalide."
            else -> "Raccourci audio indisponible."
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        return
    }
    val opened = runCatching { context.startActivity(intent) }.isSuccess
    if (opened && item.audioType == "pocketcasts") requestPocketCastsResume(context)
    if (!opened) {
        // If Android rejects a link targeted at the installed Audible app, let the user open
        // the same validated link through the normal Android app/browser chooser instead.
        val fallback = item.audioType == "audible" && intent.`package` == AUDIBLE_PACKAGE &&
            isAudibleUrl(item.externalUrl) &&
            runCatching { context.startActivity(externalWebIntent(item.externalUrl.trim())) }.isSuccess
        val tuneInFallback = item.audioType == "tunein" && intent.`package` in tuneInPackages &&
            tuneInStationUrl(item.externalUrl)?.let { url -> runCatching { context.startActivity(externalWebIntent(url)) }.isSuccess } == true
        if (!fallback && !tuneInFallback) Toast.makeText(context, "Aucune application ne peut ouvrir ce raccourci.", Toast.LENGTH_LONG).show()
    }
}

/** The widget's PendingIntent opens our own activity, not a nested external chooser.
 * FileProvider access is granted by Coccinelle itself when launching the player. */
internal fun widgetAudioIntent(context: Context, playlistId: String): Intent = Intent(context, WidgetAudioActivity::class.java).apply {
    action = "fr.deckandroid.app.PLAY_WIDGET_AUDIO"
    data = Uri.Builder().scheme("coccinelle").authority("audio").appendPath(playlistId).build()
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

class WidgetAudioActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.data?.takeIf { it.scheme == "coccinelle" && it.authority == "audio" }?.lastPathSegment
        val item = DeckData.playlists(this).firstOrNull { it.id == id }
        if (item == null) Toast.makeText(this, "Ce raccourci audio n’existe plus.", Toast.LENGTH_LONG).show()
        else launchAudioShortcut(this, item, allowSessionProbe = false)
        finish()
    }
}
