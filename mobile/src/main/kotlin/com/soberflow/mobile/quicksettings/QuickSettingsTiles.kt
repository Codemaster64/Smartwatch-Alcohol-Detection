package com.soberflow.mobile.quicksettings

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.soberflow.mobile.data.MobileSessionRepository
import com.soberflow.mobile.ui.MainActivity
import com.soberflow.mobile.ui.QuickAddBottomSheetActivity
import kotlinx.coroutines.runBlocking

/**
 * Quick Settings Tile 1: Displays live current BAC + Pixel Watch HR delta.
 * Tapping opens the full dual-curve dashboard.
 */
class BacStatusQsTileService : TileService() {

    override fun onStartListening() {
        refreshTile()
    }

    override fun onClick() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val pi = PendingIntent.getActivity(this, 201, intent, PendingIntent.FLAG_IMMUTABLE)
        startActivityAndCollapse(pi)
    }

    private fun refreshTile() {
        val snap = runBlocking { MobileSessionRepository.currentSnapshot(this@BacStatusQsTileService) }
        qsTile?.apply {
            state = if (snap.isActiveSession) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = if (snap.isActiveSession) "${snap.formattedPromille()} · HR ${snap.formattedHrDelta()}" else "0.00‰"
            subtitle = if (snap.isActiveSession) "Sober ${snap.formattedSoberCountdown()}" else "Sober"
            updateTile()
        }
    }
}

/**
 * Quick Settings Tile 2: Dedicated "+ Add Alcohol" quick-entry trigger.
 * Opens QuickAddBottomSheetActivity directly (including over the lock screen).
 */
class AddAlcoholQsTileService : TileService() {

    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            label = "Add Alcohol"
            subtitle = "+Beer · +Wine · +Custom"
            updateTile()
        }
    }

    override fun onClick() {
        val intent = Intent(this, QuickAddBottomSheetActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val pi = PendingIntent.getActivity(this, 202, intent, PendingIntent.FLAG_IMMUTABLE)
        startActivityAndCollapse(pi)
    }
}
