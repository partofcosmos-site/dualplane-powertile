package com.dualplane.powertile

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.util.concurrent.Executors

class PopWindowTileService : TileService() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun applyTile(active: Boolean, subtitle: String) {
        val tile = qsTile ?: return
        tile.label = "Pop / Move"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        io.execute {
            val ok = ShizukuShell.hasPermission()
            val sub = if (ok) "Freeform / Desk" else if (ShizukuShell.isBinderAlive()) "Tap to Grant" else "Shizuku Off"
            main.post { applyTile(ok, sub) }
        }
    }

    override fun onClick() {
        super.onClick()
        applyTile(true, "Popping...")
        io.execute {
            val (ok, msg) = WorkspaceDeskEngine.popOrOverflowFocused(applicationContext)
            main.post { applyTile(ok, msg) }
        }
    }
}
