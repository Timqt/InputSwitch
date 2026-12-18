package com.inputswitch.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Watches whether an input method window is on screen and publishes that
 * state so the floating bubble can appear only while a keyboard is up.
 *
 * InputMethodManager.isActive() cannot answer this from a background
 * process (it only tracks the calling process's own windows), but an
 * accessibility service sees every window, including the IME one.
 *
 * Window events only — nothing about the content of any app is read
 * (canRetrieveWindowContent is false).
 */
class ImeWatcherService : AccessibilityService() {

    companion object {
        @Volatile var imeShown = false
            private set

        fun enabled(context: android.content.Context): Boolean {
            val cn = android.content.ComponentName(
                context, ImeWatcherService::class.java
            ).flattenToString()
            val list = android.provider.Settings.Secure.getString(
                context.contentResolver, "enabled_accessibility_services"
            )
            return list?.contains(cn) == true
        }
    }

    override fun onServiceConnected() {
        serviceInfo = AccessibilityServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPES_ALL_MASK
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            notificationTimeout = 200
        }
        publishCurrentState()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) {
            publishCurrentState()
        }
    }

    override fun onInterrupt() {}

    /** True when some window of type TYPE_INPUT_METHOD is currently shown. */
    private fun publishCurrentState() {
        val shown = getWindows().any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        if (shown != imeShown) {
            imeShown = shown
            Log.i("InputSwitch", "ImeWatcher: imeShown=$shown")
        }
    }
}
