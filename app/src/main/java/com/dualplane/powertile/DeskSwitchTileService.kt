package com.dualplane.powertile

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.util.concurrent.Executors

class DeskSwitchTileService : TileService() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun applyTile(active: Boolean, subtitle: String) {
        val tile = qsTile ?: return
        tile.label = "Desk Switch"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        io.execute {
            val sub = WorkspaceDeskEngine.summarySubtitle()
            val alive = ShizukuShell.hasPermission()
            main.post { applyTile(alive, sub) }
        }
    }

    override fun onClick() {
        super.onClick()
        applyTile(true, "Switching...")
        io.execute {
            val (ok, msg) = WorkspaceDeskEngine.cycleNextDesk(applicationContext)
            main.post { applyTile(ok, msg) }
        }
    }
}
