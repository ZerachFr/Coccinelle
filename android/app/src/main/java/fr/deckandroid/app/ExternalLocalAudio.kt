package fr.deckandroid.app

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

internal const val MAX_LOCAL_PLAYLIST_TRACKS = 200
internal val playlistMimeTypes = listOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "audio/mpegurl", "application/x-mpegurl")
internal data class ExternalPlayer(val component: ComponentName, val label: String, val mime: String)

internal fun localAudioDisplayName(path: String): String = if (path.startsWith("missing-audio:")) "Fichier absent : " + path.removePrefix("missing-audio:") else File(path).name.replace(Regex("^(?:restored-[0-9]+-)*(?:[0-9]+_)?[0-9a-fA-F-]{36}-"), "")

/** Never grant a path outside the application's private audio folder. */
private fun privateAudioUri(context: Context, path: String): Uri? = runCatching {
    val root = File(context.filesDir, "audio").canonicalFile
    val file = File(path).canonicalFile
    if (!file.path.startsWith(root.path + File.separator) || !file.isFile || !file.canRead()) null
    else FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
}.getOrNull()

private fun target(uri: Uri, mime: String, tracks: List<Uri> = emptyList()): Intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    .apply { clipData = ClipData.newRawUri("Audio Coccinelle", uri).apply { tracks.forEach { addItem(ClipData.Item(it)) } } }

internal fun localAudioTargetIntent(context: Context, item: Playlist): Intent? {
    val uri = privateAudioUri(context, item.localAudioPath) ?: return null
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(File(item.localAudioPath).extension.lowercase()) ?: "audio/*"
    return target(uri, mime)
}

/** An M3U with explicitly granted content URIs; the external player must itself support them. */
internal fun localPlaylistTargetIntents(context: Context, item: Playlist): List<Intent> {
    if (item.localAudioPaths.isEmpty() || item.localAudioPaths.size > MAX_LOCAL_PLAYLIST_TRACKS) return emptyList()
    val tracks = item.localAudioPaths.map { privateAudioUri(context, it) ?: return emptyList() }
    return runCatching {
        val cache = File(context.cacheDir, "local-playlists").apply { mkdirs() }
        val name = UUID.nameUUIDFromBytes(item.id.toByteArray(Charsets.UTF_8)).toString()
        val playlist = File(cache, "$name.m3u")
        playlist.writeText("#EXTM3U\n" + tracks.joinToString("\n") + "\n", Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", playlist)
        playlistMimeTypes.map { target(uri, it, tracks) }
    }.getOrDefault(emptyList())
}

private fun targets(context: Context, item: Playlist): List<Intent> = when (item.audioType) {
    "local" -> listOfNotNull(localAudioTargetIntent(context, item))
    "local_playlist" -> localPlaylistTargetIntents(context, item)
    else -> emptyList()
}

internal fun externalAudioPlayers(context: Context, item: Playlist): List<ExternalPlayer> = candidates(context, targets(context, item))

private fun candidates(context: Context, intents: List<Intent>): List<ExternalPlayer> {
    val players = linkedMapOf<ComponentName, ExternalPlayer>()
    for (intent in intents) {
        val mime = intent.type ?: continue
        for (result in runCatching { context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY) }.getOrDefault(emptyList())) {
            val info = result.activityInfo
            if (!info.exported || !info.enabled || info.packageName == context.packageName || info.packageName == "android") continue
            val component = ComponentName(info.packageName, info.name)
            if (component !in players) players[component] = ExternalPlayer(component, result.loadLabel(context.packageManager).toString(), mime)
        }
    }
    return players.values.sortedWith(compareBy({ it.label.lowercase() }, { it.component.flattenToString() }))
}

internal fun preferredLocalAudioIntent(context: Context, item: Playlist): Intent? {
    val intents = targets(context, item)
    val options = candidates(context, intents)
    val exact = ComponentName.unflattenFromString(item.localPlayerComponent)
    // Migrate old package-only preferences if that package has a single compatible activity.
    val option = if (exact != null) options.firstOrNull { it.component == exact }
        else options.filter { it.component.packageName == item.localPlayerPackage }.singleOrNull()
    if (option == null) return null
    val intent = intents.firstOrNull { it.type == option.mime } ?: return null
    return Intent(intent).setPackage(option.component.packageName).setComponent(option.component)
}

internal fun localPlayerLabel(context: Context, packageName: String): String = runCatching {
    context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(packageName, 0)).toString()
}.getOrDefault(packageName)

internal fun launchLocalAudio(context: Context, item: Playlist) {
    val fresh = DeckData.playlists(context).firstOrNull { it.id == item.id && it.audioType in setOf("local", "local_playlist") } ?: item
    val direct = preferredLocalAudioIntent(context, fresh)
    if (direct == null) {
        val message = if (targets(context, fresh).isEmpty()) "Fichier audio ou playlist inaccessible. Vérifie la fiche."
        else "Lecteur indisponible ou non choisi. Configure-le dans la fiche audio avant de partir."
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        return
    }
    // Only the chosen player receives permission, including individual tracks referenced by M3U.
    // Unlike the system chooser, this does not depend on launcher/OEM selection callbacks.
    val selectedPackage = direct.component!!.packageName
    val ok = runCatching {
        val clip = requireNotNull(direct.clipData)
        for (i in 0 until clip.itemCount) context.grantUriPermission(selectedPackage, clip.getItemAt(i).uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(direct)
    }.isSuccess
    if (!ok) Toast.makeText(context, "Ce lecteur ne peut pas ouvrir le raccourci. Vérifie son choix dans la fiche.", Toast.LENGTH_LONG).show()
}
