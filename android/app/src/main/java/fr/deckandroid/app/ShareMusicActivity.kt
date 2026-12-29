package fr.deckandroid.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.AtomicFile
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private class LocalMusicShareDestination(context: Context) : MusicShareDestinationStore {
    private val file = AtomicFile(File(context.noBackupFilesDir, "music-share-destination"))
    override fun read(): String? = runCatching { file.readFully().toString(Charsets.UTF_8).takeIf(writablePlaylistId::matches) }.getOrNull()
    override fun write(id: String) {
        require(writablePlaylistId.matches(id))
        val out = file.startWrite()
        try { out.write(id.toByteArray(Charsets.UTF_8)); file.finishWrite(out) }
        catch (e: Exception) { file.failWrite(out); throw e }
    }
    override fun clear() { file.delete() }
}

/** Only an instrumentation process can provide a fake; no Intent extra controls this. */
internal object MusicShareTestHooks {
    var api: MusicShareApi? = null
    var store: MusicShareDestinationStore? = null
}
internal fun parseMusicShareIntent(intent: Intent): SharedSong {
    if (intent.action != Intent.ACTION_SEND || intent.type?.startsWith("text/") != true)
        return SharedSong.Unsupported("Partage un morceau sous forme de texte ou de lien.")
    // Only read text, never streams, URI contents or arbitrary Intent extras.
    return runCatching {
        val clip = intent.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text?.toString()
        SharedSongParser.parse(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: clip,
            intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString())
    }.getOrElse { SharedSong.Unsupported("Partage non reconnu.") }
}

open class ShareMusicActivity : ComponentActivity() {
    protected open val settingsOnly = false
    private lateinit var store: MusicShareDestinationStore
    private var song: SharedSong? = null
    private var destinationId by mutableStateOf<String?>(null)
    private var settings by mutableStateOf(false)
    private var playlistText by mutableStateOf("")
    private var checked by mutableStateOf<OwnedMusicPlaylist?>(null)
    private var title by mutableStateOf("")
    private var artist by mutableStateOf("")
    private var prepared by mutableStateOf<PreparedMusicShare?>(null)
    private var choice by mutableStateOf<String?>(null)
    private var busy by mutableStateOf(false)
    private var finished by mutableStateOf(false)
    private var notice by mutableStateOf("")
    private var pendingConsent by mutableStateOf<PendingIntent?>(null)
    private var pendingWork: ((MusicShareApi) -> Unit)? = null
    private var currentToken: String? = null
    private var api: MusicShareApi? = null

    private val authLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != RESULT_OK) authFailed("Autorisation Google annulée. Aucun ajout.")
        else try { acceptAuthorization(Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(result.data)) }
        catch (_: Exception) { authFailed("Autorisation Google non obtenue. Vérifie la configuration du prototype et ton compte.") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = if (BuildConfig.DEBUG) MusicShareTestHooks.store ?: LocalMusicShareDestination(this) else LocalMusicShareDestination(this)
        song = if (settingsOnly) null else parseMusicShareIntent(intent)
        destinationId = store.read()
        playlistText = destinationId.orEmpty()
        settings = settingsOnly || (song !is SharedSong.Unsupported && destinationId == null)
        (song as? SharedSong.Search)?.let { title = it.title; artist = it.artist }
        val choices = DeckData.playlists(this).filter { it.audioType == "youtube" && writablePlaylistId.matches(it.id) }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Coccinelle · Découvertes", style = MaterialTheme.typography.headlineSmall)
                        if (notice.isNotBlank()) Text(notice)
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        pendingConsent?.let {
                            Text("Google doit autoriser Coccinelle à gérer le compte YouTube. Cette permission est plus large que la seule playlist choisie.")
                            Button(enabled = !busy, onClick = { launchConsent(it) }) { Text("Autoriser Google") }
                        }
                        if (finished) {
                            Button(onClick = { finish() }) { Text("Fermer") }
                        } else if (settings) {
                            Text("Choisir la playlist de réception", style = MaterialTheme.typography.titleLarge)
                            Text("Coccinelle agit uniquement sur cette playlist après confirmation. La permission Google « Gérer votre compte YouTube » peut donner accès à d’autres données et playlists YouTube.")
                            if (destinationId != null) Text("Une playlist est déjà enregistrée. Tu peux la remplacer.")
                            choices.forEach { item ->
                                TextButton(enabled = !busy && pendingConsent == null, onClick = { playlistText = item.id; checked = null }) { Text(item.name) }
                            }
                            OutlinedTextField(playlistText, { playlistText = it.take(512); checked = null }, enabled = !busy && pendingConsent == null,
                                modifier = Modifier.fillMaxWidth(), label = { Text("Lien ou identifiant de playlist") }, singleLine = true)
                            Button(enabled = !busy && pendingConsent == null && playlistText.isNotBlank(), onClick = { checkPlaylist() }) { Text("Vérifier cette playlist") }
                            checked?.let { target ->
                                TargetDetails(target)
                                Button(enabled = !busy, onClick = { savePlaylist(target) }) { Text("Choisir cette playlist") }
                            }
                            if (destinationId != null) TextButton(enabled = !busy, onClick = { clearLocal() }) { Text("Effacer le choix") }
                            // Revoke remotely only in response to an explicit press.
                            if (BuildConfig.MUSIC_SHARE_OAUTH_ENABLED) TextButton(enabled = !busy, onClick = { disconnect() }) { Text("Déconnecter Google et effacer le choix") }
                            TextButton(onClick = { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://myaccount.google.com/permissions"))) } }) { Text("Gérer les accès Google") }
                            TextButton(onClick = { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://policies.google.com/privacy"))) } }) { Text("Confidentialité Google") }
                            TextButton(onClick = { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/t/terms"))) } }) { Text("Conditions YouTube") }
                            if (!settingsOnly && destinationId != null) TextButton(enabled = !busy && pendingConsent == null, onClick = { returnToShare() }) { Text("Retour au morceau") }
                        } else when (val input = song) {
                            is SharedSong.Unsupported -> Text(input.message)
                            is SharedSong.Exact -> {
                                Text("Morceau partagé depuis YouTube")
                                if (!busy && prepared == null && pendingConsent == null) Button(onClick = { prepareExact(input.videoId, true) }) { Text("Vérifier le morceau") }
                            }
                            is SharedSong.Search -> {
                                Text("Vérifie les métadonnées Shazam. Aucun lien externe n’est ouvert ; seuls le titre et l’artiste saisis seront recherchés sur YouTube.")
                                OutlinedTextField(title, { title = it.take(160); prepared = null; choice = null }, enabled = !busy && pendingConsent == null, label = { Text("Titre") }, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(artist, { artist = it.take(120); prepared = null; choice = null }, enabled = !busy && pendingConsent == null, label = { Text("Artiste (facultatif)") }, modifier = Modifier.fillMaxWidth())
                                Button(enabled = !busy && pendingConsent == null && title.isNotBlank(), onClick = { search() }) { Text("Chercher sur YouTube") }
                            }
                            null -> Unit
                        }
                        if (!settings && !finished) {
                            prepared?.let { result ->
                                TargetDetails(result.destination)
                                if (result.candidates.isEmpty()) Text("Aucun candidat vérifié. Affine le titre et l’artiste.")
                                else for (video in result.candidates) {
                                    if (song is SharedSong.Exact) Text("${video.title}\n${video.channelTitle} · ${video.duration}")
                                    else Row {
                                        RadioButton(selected = choice == video.id, enabled = !busy, onClick = { choice = video.id })
                                        Text("${video.title}\n${video.channelTitle} · ${video.duration}")
                                    }
                                }
                                Button(enabled = !busy && choice != null, onClick = { add(result) }) { Text("Ajouter à la playlist") }
                            }
                            if (song !is SharedSong.Unsupported) TextButton(enabled = !busy && pendingConsent == null, onClick = { settings = true; checked = null; prepared = null; choice = null }) { Text("Changer de playlist") }
                        }
                        if (!finished) TextButton(enabled = !busy, onClick = { finish() }) { Text("Fermer sans ajouter") }
                    }
                }
            }
        }
        if (!settings && song is SharedSong.Exact) prepareExact((song as SharedSong.Exact).videoId, false)
    }

    @Composable private fun TargetDetails(target: OwnedMusicPlaylist) {
        val privacy = when (target.privacy) { "private" -> "privée"; "unlisted" -> "non répertoriée"; else -> "publique" }
        Text("Destination : ${target.title}\nChaîne YouTube : ${target.channelTitle}\nPlaylist $privacy", style = MaterialTheme.typography.titleMedium)
    }

    private fun authFailed(message: String) {
        pendingWork = null; pendingConsent = null; busy = false; notice = message
    }
    private fun launchConsent(pending: PendingIntent) {
        pendingConsent = null; busy = true
        try { authLauncher.launch(IntentSenderRequest.Builder(pending.intentSender).build()) }
        catch (_: Exception) { authFailed("Fenêtre d’autorisation Google indisponible.") }
    }
    private fun acceptAuthorization(result: AuthorizationResult) {
        val token = result.accessToken
        if (token.isNullOrBlank() || MUSIC_YOUTUBE_SCOPE !in result.grantedScopes) {
            authFailed("L’autorisation YouTube requise n’a pas été accordée."); return
        }
        currentToken = token
        api = OfficialYouTubeShareApi(YouTubeHttpsShareTransport(token))
        val work = pendingWork
        pendingWork = null; pendingConsent = null
        work?.invoke(api!!) ?: run { busy = false }
    }
    private fun authorize(prompt: Boolean, work: (MusicShareApi) -> Unit) {
        if (busy || pendingConsent != null) return
        notice = ""; busy = true
        if (BuildConfig.DEBUG) MusicShareTestHooks.api?.let { work(it); return }
        api?.let { work(it); return }
        if (!BuildConfig.MUSIC_SHARE_OAUTH_ENABLED) { authFailed("Prototype OAuth désactivé : configure un client Google Android et reconstruis l’APK de test."); return }
        pendingWork = work
        try {
            val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(MUSIC_YOUTUBE_SCOPE))).build()
            Identity.getAuthorizationClient(this).authorize(request)
                .addOnSuccessListener(this) { result ->
                    if (result.hasResolution()) {
                        val pending = result.pendingIntent
                        if (pending == null) authFailed("Autorisation Google indisponible.")
                        else if (prompt) launchConsent(pending) else { pendingConsent = pending; busy = false }
                    } else acceptAuthorization(result)
                }.addOnFailureListener(this) { authFailed("Connexion Google impossible. Vérifie le client Android et le compte autorisé.") }
        } catch (_: Exception) { authFailed("Connexion Google indisponible.") }
    }
    private fun <T> job(prompt: Boolean = true, action: (MusicShareController) -> T, success: (T) -> Unit) {
        authorize(prompt) { service ->
            lifecycleScope.launch {
                try { val value = withContext(Dispatchers.IO) { action(MusicShareController(store, service)) }; busy = false; success(value) }
                catch (e: CancellationException) { throw e }
                catch (e: MusicShareFailure) {
                    busy = false; notice = e.userMessage
                    if (e.httpStatus == 401) {
                        val token = currentToken
                        currentToken = null; api = null
                        if (token != null) runCatching { Identity.getAuthorizationClient(this@ShareMusicActivity).clearToken(ClearTokenRequest.builder().setToken(token).build()) }
                    }
                    if (e.uncertain) { prepared = null; choice = null; finished = true }
                } catch (_: Exception) { busy = false; notice = "Opération interrompue. Vérifie ta playlist avant de réessayer." }
            }
        }
    }
    private fun checkPlaylist() {
        val raw = playlistText; checked = null
        job(action = { it.checkDestination(raw) }, success = { checked = it })
    }
    private fun savePlaylist(target: OwnedMusicPlaylist) {
        job(action = { it.saveDestination(target, true) }, success = {
            destinationId = target.id; checked = null
            if (settingsOnly) notice = "Playlist enregistrée." else returnToShare()
        })
    }
    private fun returnToShare() {
        settings = false; prepared = null; choice = null; checked = null
        (song as? SharedSong.Exact)?.let { prepareExact(it.videoId, false) }
    }
    private fun prepareExact(id: String, prompt: Boolean) {
        prepared = null; choice = null
        job(prompt, { it.prepareExact(id) }, { prepared = it; choice = it.candidates.single().id })
    }
    private fun search() {
        val t = title; val a = artist; prepared = null; choice = null
        job(action = { it.prepareSearch(t, a) }, success = { prepared = it })
    }
    private fun add(target: PreparedMusicShare) {
        val selected = choice; if (selected == null) return
        job(action = { it.add(target, selected, true) }, success = {
            finished = true; notice = if (it == MusicAddResult.ADDED) "Morceau ajouté à la playlist." else "Morceau déjà présent. Aucun doublon ajouté."
        })
    }
    private fun clearLocal() {
        // Use the same process-wide lock as insert even if no live token.
        MusicShareController.clearOnly(store)
        destinationId = null; checked = null; prepared = null; choice = null; playlistText = ""; notice = "Choix effacé sur ce téléphone."
    }
    private fun disconnect() {
        clearLocal(); currentToken = null; api = null; busy = true
        try {
            Identity.getAuthorizationClient(this).revokeAccess(RevokeAccessRequest.builder().setScopes(listOf(Scope(MUSIC_YOUTUBE_SCOPE))).build())
                .addOnSuccessListener(this) { busy = false; notice = "Autorisation Google révoquée ; choix effacé." }
                .addOnFailureListener(this) { busy = false; notice = "Choix effacé. Retire si nécessaire l’accès dans « Gérer les accès Google »." }
        } catch (_: Exception) { busy = false; notice = "Choix effacé. Retire si nécessaire l’accès dans « Gérer les accès Google »." }
    }
    override fun onDestroy() {
        pendingWork = null; pendingConsent = null; currentToken = null; api = null
        super.onDestroy()
    }
}
class ShareMusicSettingsActivity : ShareMusicActivity() { override val settingsOnly = true }
