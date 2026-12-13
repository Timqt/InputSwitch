package com.inputswitch.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restores the floating bubble / notification after a reboot. */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Prefs.floatingEnabled(context) && !Prefs.notificationEnabled(context)) return
        try {
            // Apps holding SYSTEM_ALERT_WINDOW are exempt from background FGS launch
            // restrictions; the try/catch covers notification-only setups on strict ROMs.
            context.startForegroundService(Intent(context, FloatingService::class.java))
        } catch (_: Exception) {
        }
    }
}
