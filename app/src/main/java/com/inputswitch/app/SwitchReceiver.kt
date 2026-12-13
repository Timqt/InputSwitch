package com.inputswitch.app

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Handles switch actions fired from the notification and the floating panel. */
class SwitchReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_SWITCH -> {
                val imeId = intent.getStringExtra(EXTRA_IME_ID) ?: return
                ImeSwitcher.switchOrOpenPicker(context, imeId)
                // Keep the persistent notification's "current" line in sync.
                if (Prefs.notificationEnabled(context)) {
                    val nm = context.getSystemService(NotificationManager::class.java) ?: return
                    nm.notify(FloatingService.NOTIFICATION_ID, FloatingService.buildNotification(context))
                }
            }
            ACTION_PICKER -> context.startActivity(
                android.content.Intent(context, MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(MainActivity.EXTRA_SHOW_PICKER, true)
            )
        }
    }

    companion object {
        const val ACTION_SWITCH = "com.inputswitch.app.action.SWITCH"
        const val ACTION_PICKER = "com.inputswitch.app.action.PICKER"
        const val EXTRA_IME_ID = "ime_id"
    }
}
