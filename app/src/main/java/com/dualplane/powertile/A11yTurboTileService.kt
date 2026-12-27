package com.dualplane.powertile

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class A11yTurboTileService : TileService() {

    private fun refreshTile() {
        val tile = qsTile ?: return
        val lean = A11yOnDemandEngine.isLeanModeActive(this)
        val count = A11yOnDemandEngine.getActiveCount(this)
        tile.label = "DeX A11y"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (lean) "Lean ($count)" else "Active ($count)"
        }
        tile.state = if (lean) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        A11yOnDemandEngine.applyLeanDexNow(this)
        refreshTile()
    }
}
