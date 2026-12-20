package com.inputswitch.app

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles direct switches fired from the notification. The notification only
 * carries these broadcasts while direct switching is authorized.
 */
class SwitchReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SWITCH) return
        val imeId = intent.getStringExtra(EXTRA_IME_ID) ?: return
        if (!ImeSwitcher.canDirectSwitch(context)) {
            // Revoked since this notification was built (e.g. by ADB): rebuild
            // it in its unauthorized shape, and offer the picker this once.
            refreshNotification(context)
            ImeSwitcher.openPicker(context)
            return
        }
        ImeSwitcher.switchTo(context, imeId)
        refreshNotification(context)
    }

    companion object {
        const val ACTION_SWITCH = "com.inputswitch.app.action.SWITCH"
        const val EXTRA_IME_ID = "ime_id"

        /** Rebuilds the notification in place. While it is switched off there is nothing to refresh. */
        fun refreshNotification(context: Context) {
            if (!Prefs.notificationEnabled(context)) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.notify(FloatingService.NOTIFICATION_ID, FloatingService.buildNotification(context))
        }
    }
}
