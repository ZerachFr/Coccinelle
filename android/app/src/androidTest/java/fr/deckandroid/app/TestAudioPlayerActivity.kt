package fr.deckandroid.app

import android.app.Activity
import android.os.Bundle

/** Test-only receiver for explicit audio intents; never included in the distributable APK. */
class TestAudioPlayerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); finish() }
}
