package com.dualplane.powertile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.util.concurrent.Executors

class PowerModeTileService : TileService() {

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun onStartListening() {
        super.onStartListening()
        PowerEngine.bridge(this).connectAsync()
        io.execute {
            val st = PowerEngine.sample(this, autoHealUnplugged = false)
            main.post { applyToTile(st) }
        }
    }

    override fun onClick() {
        super.onClick()
        io.execute {
            val current = PowerEngine.sample(this, autoHealUnplugged = false)
            val next = if (current.mode == PowerMode.BYPASS_PPS) PowerMode.FAST_45W else PowerMode.BYPASS_PPS
            val ok = PowerEngine.applyMode(this, next, "qs-tile")
            PowerKeeperService.sync(this, next, current.plugged)
            val updated = PowerEngine.sample(this, autoHealUnplugged = false)
            main.post {
                applyToTile(updated)
                if (!ok) {
                    val pi = PendingIntent.getActivity(
                        this, 10, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startActivityAndCollapse(pi)
                    else @Suppress("DEPRECATION") startActivityAndCollapse(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
    }

    private fun applyToTile(st: PowerState) {
        val tile = qsTile ?: return
        tile.label = if (st.mode == PowerMode.BYPASS_PPS) "PPS Bypass" else "45W SFC"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = "%.1fW \u00B7 %.0f\u00B0C".format(st.watts, st.tempC)
        }
        tile.state = if (st.mode == PowerMode.BYPASS_PPS) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }
}
