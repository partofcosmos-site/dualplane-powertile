package com.dualplane.powertile

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class SPenWriteTileService : TileService() {

    private fun refreshTile() {
        val tile = qsTile ?: return
        val mode = SPenKeyboardArbiter.getMode(this)
        val extKb = SPenKeyboardArbiter.hasExternalAlphabeticKeyboard(this)
        val writingOn = SPenKeyboardArbiter.isStylusHandwritingOn(this)
        tile.label = "S Pen Write"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (mode) {
                SPenMode.AUTO -> if (extKb) "Auto (BT Type)" else "Auto (Write)"
                SPenMode.WRITE_ON -> "Write ON"
                SPenMode.TYPE_LOCK -> "Type Lock"
            }
        }
        tile.state = if (writingOn) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        SPenKeyboardArbiter.reconcile(this)
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        SPenKeyboardArbiter.cycleMode(this)
        refreshTile()
    }
}
