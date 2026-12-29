package com.dualplane.powertile

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.util.concurrent.Executors

class PopUpModeTileService : TileService() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun applyTile(active: Boolean, subtitle: String) {
        val tile = qsTile ?: return
        tile.label = "Pop-Up Mode"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        io.execute {
            if (!ShizukuShell.isBinderAlive()) {
                main.post { applyTile(false, "Shizuku Off") }
                return@execute
            }
            if (!ShizukuShell.hasPermission()) {
                main.post { applyTile(false, "Tap to Grant") }
                return@execute
            }
            val freeform = WorkspaceDeskEngine.isDisplayFreeform()
            main.post { applyTile(freeform, if (freeform) "Taskbar Pop-Up" else "Fullscreen") }
        }
    }

    override fun onClick() {
        super.onClick()
        applyTile(true, "Switching...")
        io.execute {
            if (!ShizukuShell.isBinderAlive()) {
                main.post { applyTile(false, "Start Shizuku") }
                return@execute
            }
            if (!ShizukuShell.hasPermission()) {
                ShizukuShell.requestPermission()
                main.post { applyTile(false, "Grant Shizuku") }
                return@execute
            }
            val currentlyFreeform = WorkspaceDeskEngine.isDisplayFreeform()
            val targetEnable = !currentlyFreeform
            val (ok, msg) = WorkspaceDeskEngine.setGlobalPopupMode(applicationContext, targetEnable)
            main.post { applyTile(ok && targetEnable, msg) }
        }
    }
}
