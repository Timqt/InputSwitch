package com.inputswitch.app

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles direct switches fired from the notification (broadcast path, used
 * while direct switching is authorized). The popup path goes through
 * [SwitchPanelActivity] so the shade closes.
 */
class SwitchReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_SWITCH -> {
                val imeId = intent.getStringExtra(EXTRA_IME_ID) ?: return
                if (!ImeSwitcher.canDirectSwitch(context)) {
                    openApp(context)
                    return
                }
                ImeSwitcher.switchTo(context, imeId)
                refreshNotification(context)
            }
            ACTION_PICKER -> openApp(context)
        }
    }

    /** Last-resort fallback: the system picker needs a foreground window. */
    private fun openApp(context: Context) {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_SHOW_PICKER, true)
        )
    }

    companion object {
        const val ACTION_SWITCH = "com.inputswitch.app.action.SWITCH"
        const val ACTION_PICKER = "com.inputswitch.app.action.PICKER"
        const val EXTRA_IME_ID = "ime_id"

        fun refreshNotification(context: Context) {
            if (!Prefs.notificationEnabled(context)) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.notify(FloatingService.NOTIFICATION_ID, FloatingService.buildNotification(context))
        }
    }
}
