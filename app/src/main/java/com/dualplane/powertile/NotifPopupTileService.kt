package com.dualplane.powertile

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class NotifPopupTileService : TileService() {

    private fun refreshTile() {
        val tile = qsTile ?: return
        val mode = NotifPopupPrefs.getMode(this)
        val listenerOk = NotifPopupEngine.isNotificationListenerEnabled(this)
        val overlayOk = NotifPopupEngine.isOverlayPermissionGranted(this)

        tile.label = "Notif Pop-Up"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !listenerOk -> "Grant Notif"
                !overlayOk -> "Grant Overlay"
                else -> mode.shortLabel
            }
        }
        tile.state = if (mode != NotifOpenMode.OFF && listenerOk) {
            Tile.STATE_ACTIVE
        } else {
            Tile.STATE_INACTIVE
        }
        tile.updateTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val next = NotifPopupPrefs.getMode(this).next()
        NotifPopupPrefs.setMode(this, next)
        if (next == NotifOpenMode.OFF) {
            NotifPopupOverlayHud.dismiss()
        }
        PowerKeeperService.ensureRunningForNotifPopup(this)
        refreshTile()
    }
}
