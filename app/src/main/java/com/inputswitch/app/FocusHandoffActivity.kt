package com.inputswitch.app

import android.app.Activity
import android.os.Bundle

/**
 * Invisible one-shot: holds focus for a moment so the IME client changes,
 * which is what makes the system close the IME picker it is showing.
 */
class FocusHandoffActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // The hand-off is this window registering as IME client, which happens
        // right after this callback — hence leaving from the next message.
        if (hasFocus) window.decorView.post {
            finish()
            overridePendingTransition(0, 0)
        }
    }
}
