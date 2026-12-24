package com.inputswitch.app

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile. Tap: cycle between the last two keyboards when direct
 * switching is authorized; otherwise pop the system picker. The tile label
 * always shows the current keyboard.
 */
class SwitchTileService : TileService() {

    override fun onStartListening() {
        // Opening the shade is a fresh chance to notice keyboards switched outside
        // our app (covers tile-only setups where FloatingService is not running).
        ImeSwitcher.recordSeenIme(this)
        updateTile()
    }

    override fun onTileAdded() {
        updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        if (ImeSwitcher.canDirectSwitch(this)) {
            ImeSwitcher.cycle(this)
        } else {
            val intent = Intent(this, PickerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(
                        this, 0, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        tile.label = ImeSwitcher.currentImeLabel(applicationContext)
        // A never-updated tile stays STATE_UNAVAILABLE and won't receive clicks.
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
