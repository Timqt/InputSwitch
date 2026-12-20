package com.inputswitch.app

import android.app.Activity
import android.content.Intent
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent

/**
 * Invisible trampoline that brings up the system IME picker from a background
 * entry point (bubble, notification, QS tile) while direct switching is off.
 *
 * The picker is only shown to the window that is the current IME client —
 * never a Service or an overlay — and the system ties it to that client: on
 * Android 11+ it is closed when that client is unbound. A picker that
 * outlives its client is stranded (it keeps the focus but takes no input), so
 * this activity outlives the picker instead of the other way round: it asks
 * for the picker and only leaves once the picker is gone.
 *
 * "Gone" is learned from the picker itself, which is why there are several
 * ways out: it hands focus back (it takes focus when it closes on a pick),
 * the default keyboard changes, or — on ROMs whose picker never takes focus
 * and closes silently — a touch lands here, which it only does once the
 * picker no longer swallows touches. That last touch is the one case the
 * user pays for with a repeated tap.
 */
class PickerActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())

    /** The picker has been asked for; from here on only evidence that it closed may end us. */
    private var requested = false

    /** The picker took focus once; focus coming back means it closed. */
    private var focusWentToPicker = false

    private var leaving = false

    private val showPicker = Runnable {
        requested = true
        DebugLog.add("system picker requested")
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, imeChanged
        )
        ImeSwitcher.showPicker(this)
    }

    /** The user picked another keyboard: the picker has done its job. */
    private val imeChanged = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = close("keyboard picked")
    }

    /** Never got focus, so never asked for anything: just get out of the way. */
    private val abandon = Runnable { close("no window focus") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)
        if (savedInstanceState == null) {
            handler.postDelayed(abandon, FOCUS_TIMEOUT_MS)
        } else {
            // Recreated mid-flight: the picker was already asked for, just wait for it to close.
            requested = true
            focusWentToPicker = true
            contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, imeChanged
            )
        }
    }

    /**
     * Asked again while still here: the picker went away without handing
     * focus back (a ROM on which it never takes focus) and the bubble was
     * tapped once more. The bubble sits above this window, so that tap can
     * only arrive this way — bring the picker back rather than doing nothing.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Before the first request the pending one still covers this ask.
        if (requested && !leaving) ImeSwitcher.showPicker(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            if (focusWentToPicker) {
                // The picker just closed and handed focus back.
                close("picker closed")
                return
            }
            handler.removeCallbacks(abandon)
            // This window only registers as the IME client just after this
            // callback returns (one traversal later before Android 11), which
            // is why the request cannot be made from in here.
            handler.postDelayed(showPicker, CLIENT_READY_DELAY_MS)
        } else {
            handler.removeCallbacks(showPicker)
            if (requested) {
                focusWentToPicker = true
                DebugLog.add("picker took focus")
            }
        }
    }

    /**
     * The picker swallows every touch on the screen while it is up, so a touch
     * only lands here once it is gone. It was meant for the app underneath and
     * cannot be passed on — the user has to repeat that one tap.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (requested && event.actionMasked == MotionEvent.ACTION_DOWN) close("touch")
        return super.dispatchTouchEvent(event)
    }

    /**
     * A key only gets here on ROMs whose picker takes no focus — and there it
     * cannot take the key either, so Back cannot close it by itself. The
     * system closes the picker when the IME client changes, hence the
     * hand-off; the trampoline then gets focus back and leaves as usual.
     */
    override fun onBackPressed() {
        if (requested) {
            startActivity(
                Intent(this, FocusHandoffActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (requested) contentResolver.unregisterContentObserver(imeChanged)
        super.onDestroy()
    }

    private fun close(reason: String) {
        if (leaving) return
        leaving = true
        DebugLog.add("picker closed: $reason")
        handler.removeCallbacksAndMessages(null)
        finish()
        overridePendingTransition(0, 0)
    }

    private companion object {
        private const val CLIENT_READY_DELAY_MS = 300L
        private const val FOCUS_TIMEOUT_MS = 2000L
    }
}
