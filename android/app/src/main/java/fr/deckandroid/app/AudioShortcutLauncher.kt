package fr.deckandroid.app

import android.content.ClipData
import android.content.Context
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.chooser.ChooserResult
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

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

internal fun localAudioTargetIntent(context: Context, item: Playlist): Intent? {
    val file = File(item.localAudioPath)
    if (!file.isFile || !file.canRead()) return null
    return runCatching {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "audio/*"
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            .apply { clipData = ClipData.newRawUri("Audio Coccinelle", uri) }
    }.getOrNull()
}

internal fun preferredLocalAudioIntent(context: Context, item: Playlist): Intent? {
    if (item.localPlayerPackage.isBlank()) return null
    val direct = localAudioTargetIntent(context, item)?.setPackage(item.localPlayerPackage) ?: return null
    return direct.takeIf { runCatching { it.resolveActivity(context.packageManager) != null }.getOrDefault(false) }
}

internal fun localPlayerLabel(context: Context, packageName: String): String = runCatching {
    context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(packageName, 0)).toString()
}.getOrDefault(packageName)

private const val PLAYER_SELECTED = "fr.deckandroid.app.LOCAL_PLAYER_SELECTED"

private fun localAudioChooser(context: Context, item: Playlist, target: Intent): Intent {
    // The system is allowed to fill in the chosen-component extra, but the callback is explicit,
    // one-shot, non-exported and scoped to the current library item.
    val callback = Intent(context, LocalPlayerSelectedReceiver::class.java).apply {
        action = PLAYER_SELECTED
        data = Uri.Builder().scheme("coccinelle").authority("audio-player").appendPath(item.id).build()
    }
    val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
    val token = PendingIntent.getBroadcast(context, 0, callback, PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_ONE_SHOT or mutable)
    return Intent.createChooser(target, "Choisir et mémoriser le lecteur", token.intentSender)
        .apply { clipData = target.clipData }
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
}

class LocalPlayerSelectedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PLAYER_SELECTED) return
        val id = intent.data?.takeIf { it.scheme == "coccinelle" && it.authority == "audio-player" }?.lastPathSegment ?: return
        val item = DeckData.playlists(context).firstOrNull { it.id == id && it.audioType == "local" } ?: return
        @Suppress("DEPRECATION")
        val component = if (Build.VERSION.SDK_INT >= 35) {
            intent.getParcelableExtra(Intent.EXTRA_CHOOSER_RESULT, ChooserResult::class.java)?.selectedComponent
                ?: intent.getParcelableExtra(Intent.EXTRA_CHOSEN_COMPONENT, ComponentName::class.java)
        } else if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_CHOSEN_COMPONENT, ComponentName::class.java)
        else intent.getParcelableExtra<ComponentName>(Intent.EXTRA_CHOSEN_COMPONENT)
        val selected = component?.packageName?.takeIf { it != context.packageName } ?: return
        val updated = item.copy(localPlayerPackage = selected)
        if (preferredLocalAudioIntent(context, updated) != null) DeckData.setLocalPlayerPackage(context, id, selected)
    }
}

private fun launchLocalAudio(context: Context, item: Playlist) {
    val target = localAudioTargetIntent(context, item)
    if (target == null) {
        Toast.makeText(context, "Fichier audio introuvable ou inaccessible.", Toast.LENGTH_LONG).show()
        return
    }
    // Read the latest preference; the chooser broadcast may have arrived after the UI was composed.
    val fresh = DeckData.playlists(context).firstOrNull { it.id == item.id && it.audioType == "local" } ?: item
    if (fresh.localPlayerPackage.isNotBlank()) {
        val direct = preferredLocalAudioIntent(context, fresh)
        if (direct != null && runCatching { context.startActivity(direct) }.isSuccess) return
        DeckData.setLocalPlayerPackage(context, fresh.id, "")
        Toast.makeText(context, "Le lecteur mémorisé n’est plus disponible. Choisis-en un autre.", Toast.LENGTH_LONG).show()
    }
    runCatching { context.startActivity(localAudioChooser(context, fresh, target)) }.onFailure {
        Toast.makeText(context, "Aucune application ne peut ouvrir ce fichier audio.", Toast.LENGTH_LONG).show()
    }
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
    "local" -> preferredLocalAudioIntent(context, item)
        ?: localAudioTargetIntent(context, item)?.let { localAudioChooser(context, item, it) }
    "youtube" -> externalWebIntent(playlistUrl(item))
    else -> null
}

internal fun launchAudioShortcut(context: Context, item: Playlist) {
    if (item.audioType == "local") { launchLocalAudio(context, item); return }
    val intent = runCatching { audioShortcutIntent(context, item) }.getOrNull()
    if (intent == null) {
        val message = when (item.audioType) {
            "pocketcasts" -> "Pocket Casts n'est pas installé."
            "audible" -> "Audible ou le lien de ce livre n'est pas disponible."
            "local" -> "Fichier audio introuvable ou inaccessible."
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
        if (!fallback) Toast.makeText(context, "Aucune application ne peut ouvrir ce raccourci.", Toast.LENGTH_LONG).show()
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
        else launchAudioShortcut(this, item)
        finish()
    }
}
