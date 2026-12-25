package com.dualplane.powertile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class PowerModeTileService : TileService() {

    override fun onStartListening() { super.onStartListening(); refreshTile() }

    override fun onClick() {
        super.onClick()
        val current = PowerEngine.sample(this, autoHealUnplugged = false)
        val next = if (current.mode == PowerMode.BYPASS_PPS) PowerMode.FAST_45W else PowerMode.BYPASS_PPS
        val ok = PowerEngine.applyMode(this, next)
        PowerKeeperService.sync(this, next, current.plugged)
        if (!ok) {
            val pi = PendingIntent.getActivity(
                this, 10, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startActivityAndCollapse(pi)
            else @Suppress("DEPRECATION") startActivityAndCollapse(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val st = PowerEngine.sample(this, autoHealUnplugged = true)
        tile.label = if (st.mode == PowerMode.BYPASS_PPS) "PPS Bypass" else "45W SFC"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = "%.1fW ? %.0f?C".format(st.watts, st.tempC)
        tile.state = if (st.mode == PowerMode.BYPASS_PPS) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
