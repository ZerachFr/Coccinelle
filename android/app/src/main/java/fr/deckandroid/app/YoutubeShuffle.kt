package fr.deckandroid.app

import android.content.Context
import android.content.Intent
import android.net.Uri

internal const val YOUTUBE_MUSIC_PACKAGE = "com.google.android.apps.youtube.music"

internal object YoutubeShuffle {
    // Migrate the 114 experiment's choice without resetting a user's active state.
    private const val PREFS = "youtube_shuffle_experiment"
    private const val ENABLED = "enabled"

    fun enabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, 0)
        if (prefs.contains(ENABLED)) return prefs.getBoolean(ENABLED, false)
        val active = prefs.getString("mode", "OFF") in setOf("LINK", "SESSION")
        prefs.edit().putBoolean(ENABLED, active).remove("mode").remove("result").apply()
        return active
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, 0).edit().putBoolean(ENABLED, enabled).remove("mode").remove("result").apply()
    }
}

/** Only alter the outbound playlist link; keep the exact order and encoding of other parameters. */
internal fun withYoutubePlaylistShuffle(url: String, enabled: Boolean): String {
    val uri = Uri.parse(url)
    if (uri.scheme != "https" || uri.host !in setOf("music.youtube.com", "www.youtube.com", "youtube.com", "youtu.be")
        || uri.userInfo != null || uri.port !in setOf(-1, 443) || uri.getQueryParameter("list").isNullOrBlank()) return url
    val parameters = uri.encodedQuery.orEmpty().split('&').filterNot {
        Uri.decode(it.substringBefore('=')).equals("shuffle", ignoreCase = true)
    }.toMutableList()
    if (enabled) parameters.add("shuffle=1")
    return uri.buildUpon().encodedQuery(parameters.joinToString("&")).build().toString()
}

internal fun youtubePlaylistIntent(item: Playlist, enabled: Boolean): Intent =
    externalWebIntent(withYoutubePlaylistShuffle(playlistUrl(item), enabled)).apply {
        // Preserve the successful route from 114. Android can start an explicit package without
        // a package visibility query. The shared launcher retries the standard URL if unavailable.
        if (enabled) setPackage(YOUTUBE_MUSIC_PACKAGE)
    }
