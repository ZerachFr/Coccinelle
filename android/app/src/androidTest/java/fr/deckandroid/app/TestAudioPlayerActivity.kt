package fr.deckandroid.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/** Test-only external receiver: open every granted content URI from a separate package/process. */
class TestAudioPlayerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val result = Intent("fr.deckandroid.app.TEST_AUDIO_READ_RESULT").setPackage("fr.deckandroid.app")
        runCatching {
            val uri = requireNotNull(intent.data)
            result.putExtra("mime", intent.type)
            val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            val size = if (intent.type.orEmpty().contains("mpegurl", ignoreCase = true)) {
                val lines = bytes.toString(Charsets.UTF_8).lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.toList()
                lines.map { contentResolver.openInputStream(Uri.parse(it))!!.use { stream -> stream.readBytes().size } }.toIntArray()
            } else intArrayOf(bytes.size)
            result.putExtra("sizes", size)
        }.onFailure { result.putExtra("error", it.javaClass.simpleName + ": " + it.message) }
        sendBroadcast(result)
        finish()
    }
}
