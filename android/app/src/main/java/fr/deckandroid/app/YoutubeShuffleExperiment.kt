package fr.deckandroid.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

internal object ShuffleSettings {
    private const val PREFS = "youtube_shuffle_experiment"
    fun mode(context: Context): ShuffleExperimentMode = runCatching {
        ShuffleExperimentMode.valueOf(context.getSharedPreferences(PREFS, 0).getString("mode", "OFF") ?: "OFF")
    }.getOrDefault(ShuffleExperimentMode.OFF)
    fun setMode(context: Context, mode: ShuffleExperimentMode) {
        YoutubeShuffleExperiment.cancel()
        context.getSharedPreferences(PREFS, 0).edit().putString("mode", mode.name)
            .putString("result", "Aucun essai dans ce mode.").apply()
    }
    fun result(context: Context): String = context.getSharedPreferences(PREFS, 0)
        .getString("result", "Aucun essai.") ?: "Aucun essai."
    fun result(context: Context, message: String) {
        context.getSharedPreferences(PREFS, 0).edit().putString("result", message).apply()
    }
}

internal fun youtubeShuffleUrl(item: Playlist, mode: ShuffleExperimentMode): String =
    if (mode == ShuffleExperimentMode.LINK) Uri.parse(playlistUrl(item)).buildUpon().appendQueryParameter("shuffle", "1").build().toString()
    else playlistUrl(item)

internal fun youtubeMusicTarget(context: Context, item: Playlist, mode: ShuffleExperimentMode): Intent? =
    externalWebIntent(youtubeShuffleUrl(item, mode)).setPackage(YOUTUBE_MUSIC_PACKAGE)
        .takeIf { it.resolveActivity(context.packageManager)?.packageName == YOUTUBE_MUSIC_PACKAGE }

/** A short-lived controller for a single explicit launch, never a global audio command or notification reader. */
@androidx.annotation.OptIn(UnstableApi::class)
internal object YoutubeShuffleExperiment {
    private val handler = Handler(Looper.getMainLooper())
    private var active: Probe? = null

    fun cancel() {
        active?.close()
        active = null
    }

    /** Returns false for every ordinary shortcut and with the experiment disabled. */
    fun launchIfEnabled(
        context: Context, item: Playlist, allowSessionProbe: Boolean = true,
        resolveTarget: (Context, Playlist, ShuffleExperimentMode) -> Intent? = ::youtubeMusicTarget,
        fallback: () -> Unit
    ): Boolean {
        val app = context.applicationContext
        val mode = ShuffleSettings.mode(app)
        if (item.audioType != "youtube" || mode == ShuffleExperimentMode.OFF) return false
        // NoDisplay widget activities must open their target immediately, not after a background bind.
        if (mode == ShuffleExperimentMode.SESSION && !allowSessionProbe) return false
        val target = runCatching { resolveTarget(app, item, mode) }.getOrNull()?.takeIf { it.`package` == YOUTUBE_MUSIC_PACKAGE }
        if (target == null) {
            report(app, "Aléatoire : YouTube Music indisponible. Ouverture habituelle.")
            fallback(); return true
        }
        if (mode == ShuffleExperimentMode.LINK) {
            if (open(app, target)) report(app, "Lien shuffle=1 envoyé. Vérifie le mode aléatoire dans YouTube Music.")
            else { report(app, "Lien expérimental refusé. Ouverture habituelle."); fallback() }
            return true
        }
        val service = publicService(app)
        if (service == null) {
            if (!open(app, target)) fallback()
            report(app, "Session : aucun service multimédia YouTube Music accessible. Lecture habituelle.")
            return true
        }
        val probe = Probe(app, item.id, target, fallback)
        active = probe
        probe.connect(service)
        return true
    }

    private fun report(app: Context, message: String) {
        ShuffleSettings.result(app, message)
        Toast.makeText(app, message, Toast.LENGTH_LONG).show()
    }

    private fun open(app: Context, intent: Intent): Boolean = runCatching { app.startActivity(intent) }.isSuccess

    /** Discovery is explicitly scoped to YouTube Music and skips non-exported or permission-gated services. */
    private fun publicService(app: Context): ComponentName? {
        val actions = listOf("androidx.media3.session.MediaLibraryService", "androidx.media3.session.MediaSessionService", "android.media.browse.MediaBrowserService")
        for (action in actions) {
            val matches = runCatching {
                app.packageManager.queryIntentServices(Intent(action).setPackage(YOUTUBE_MUSIC_PACKAGE), 0)
            }.getOrDefault(emptyList()).mapNotNull { it.serviceInfo }.filter {
                it.packageName == YOUTUBE_MUSIC_PACKAGE && it.exported && it.enabled &&
                    (it.permission == null || ContextCompat.checkSelfPermission(app, it.permission) == PackageManager.PERMISSION_GRANTED)
            }
            // Do not guess if the service type has multiple distinct public endpoints.
            if (matches.size == 1) return ComponentName(matches.single().packageName, matches.single().name)
            if (matches.size > 1) return null
        }
        return null
    }

    private class Probe(private val app: Context, private val playlistId: String, private val target: Intent, private val fallback: () -> Unit) {
        private var closed = false
        private var launched = false
        private var future: ListenableFuture<MediaController>? = null
        private val token = Any()

        fun close() {
            if (closed) return
            closed = true
            handler.removeCallbacksAndMessages(token)
            future?.let { runCatching { MediaController.releaseFuture(it) } }
            future = null
        }

        private fun later(ms: Long, action: () -> Unit) {
            handler.postAtTime({ if (!closed) action() }, token, SystemClock.uptimeMillis() + ms)
        }

        private fun launchNormally() {
            if (launched || closed) return
            launched = true
            if (!open(app, target)) fallback()
        }

        private fun finish(message: String) {
            if (closed) return
            launchNormally()
            report(app, message)
            close()
            if (active === this) active = null
        }

        fun connect(service: ComponentName) {
            // Connection is measured before opening the link so stale playback can never be mistaken for it.
            val connectionDeadline = SystemClock.uptimeMillis() + 1600
            later(1600) { if (!launched) finish("Session : connexion trop lente. Lecture habituelle.") }
            runCatching {
                val pending = MediaController.Builder(app, SessionToken(app, service)).buildAsync()
                future = pending
                pending.addListener({
                    if (!closed) runCatching session@{
                        if (SystemClock.uptimeMillis() >= connectionDeadline) {
                            finish("Session : connexion trop lente. Lecture habituelle.")
                            return@session
                        }
                        val controller = pending.get() // listener only executes after completion
                        if (!controller.isConnected || controller.connectedToken?.packageName != YOUTUBE_MUSIC_PACKAGE) {
                            finish("Session : identité YouTube Music non confirmée. Lecture habituelle.")
                            return@session
                        }
                        if (!controller.isCommandAvailable(Player.COMMAND_GET_CURRENT_MEDIA_ITEM) ||
                            !controller.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE)) {
                            finish("Session : commande aléatoire ou lecture du contexte indisponible.")
                            return@session
                        }
                        val previous = identity(controller)
                        if (exactPlaylistMatch(previous, playlistId)) {
                            finish("Session : cette playlist est déjà chargée ; aucun changement de l’ancienne file.")
                            return@session
                        }
                        launched = true
                        if (!open(app, target)) {
                            fallback()
                            finish("Session : ouverture YouTube Music refusée. Aucun changement de lecture.")
                            return@session
                        }
                        observe(controller, previous, SystemClock.uptimeMillis() + 4000)
                    }.onFailure { finish("Session : connexion refusée ou interrompue. Lecture habituelle.") }
                }, ContextCompat.getMainExecutor(app))
            }.onFailure { finish("Session : service inaccessible. Lecture habituelle.") }
        }

        private fun identity(controller: MediaController): ShuffleMediaIdentity? = controller.currentMediaItem?.let {
            ShuffleMediaIdentity(it.mediaId, it.requestMetadata.mediaUri?.toString())
        }

        private fun observe(controller: MediaController, previous: ShuffleMediaIdentity?, deadline: Long) {
            if (closed) return
            runCatching {
                val readable = controller.isConnected && controller.isCommandAvailable(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
                val supported = controller.isConnected && controller.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE)
                if (controller.connectedToken?.packageName != YOUTUBE_MUSIC_PACKAGE || !supported || !readable) {
                    finish("Session : commande ou contexte devenu indisponible. Aucun changement.")
                    return
                }
                val current = identity(controller)
                val commandAllowed = mayShuffleNewPlaylist(YOUTUBE_MUSIC_PACKAGE, supported, readable, true, previous, current, playlistId, controller.isPlaying)
                val decision = shuffleProbeDecision(commandAllowed, SystemClock.uptimeMillis(), deadline)
                if (decision == ShuffleProbeDecision.SEND) {
                    controller.setShuffleModeEnabled(true)
                    later(500) {
                        runCatching {
                            if (controller.isConnected && controller.connectedToken?.packageName == YOUTUBE_MUSIC_PACKAGE &&
                                controller.isCommandAvailable(Player.COMMAND_GET_CURRENT_MEDIA_ITEM) && exactPlaylistMatch(identity(controller), playlistId) &&
                                controller.shuffleModeEnabled) finish("Session : aléatoire annoncé actif. Vérifie l’ordre dans YouTube Music.")
                            else finish("Session : commande envoyée, état non confirmé par YouTube Music.")
                        }.onFailure { finish("Session : commande envoyée, état non confirmé.") }
                    }
                } else if (decision == ShuffleProbeDecision.TIMEOUT) {
                    finish("Session : nouvelle playlist non confirmée. Aucun changement de la file.")
                } else later(180) { observe(controller, previous, deadline) }
            }.onFailure { finish("Session interrompue. Aucun autre lecteur commandé.") }
        }
    }
}
