package com.inputswitch.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings

/**
 * Invisible helper behind the notification's switch buttons when direct
 * switching is not authorized: launching an Activity makes the system close
 * the notification shade (a broadcast cannot), so the floating panel can be
 * shown right on top of whatever is underneath. Finishes immediately, the
 * user only ever sees the panel.
 */
class SwitchPanelActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
        finish()
        overridePendingTransition(0, 0)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
        finish()
    }

    private fun handle(intent: Intent?) {
        val imeId = intent?.getStringExtra(SwitchReceiver.EXTRA_IME_ID)
        if (imeId != null && ImeSwitcher.canDirectSwitch(this)) {
            // Permission was granted since the notification was built.
            ImeSwitcher.switchTo(this, imeId)
            SwitchReceiver.refreshNotification(this)
            return
        }
        if (Settings.canDrawOverlays(this)) {
            startForegroundService(
                Intent(this, FloatingService::class.java).setAction(FloatingService.ACTION_SHOW_PANEL)
            )
        } else {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(MainActivity.EXTRA_SHOW_PICKER, true)
            )
        }
    }
}
