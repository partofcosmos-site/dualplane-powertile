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
    @Volatile private var listening = false

    private val pollRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!listening) return
            io.execute {
                val st = PowerEngine.sample(this@PowerModeTileService, autoHealUnplugged = false)
                main.post {
                    if (listening) {
                        applyToTile(st)
                        main.postDelayed(pollRunnable, 2000L)
                    }
                }
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        listening = true
        PowerEngine.bridge(this).connectAsync()
        main.removeCallbacks(pollRunnable)
        main.post(pollRunnable)
    }

    override fun onStopListening() {
        listening = false
        main.removeCallbacks(pollRunnable)
        super.onStopListening()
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
        tile.label = when {
            st.stageBActive -> "Stage B Hold"
            st.mode == PowerMode.BYPASS_PPS -> "PPS Bypass"
            else -> "45W SFC"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                st.weakAdapterDrain -> "Weak %.0fmA \u00B7 %d%%".format(st.currentMa, st.levelPct)
                st.stageBActive -> "Hold \u00B7 %d%% \u00B7 %.0f\u00B0C".format(st.levelPct, st.tempC)
                st.mode == PowerMode.BYPASS_PPS && st.pmicBypassConfirmed -> "Bypass \u00B7 %.1fW \u00B7 %d%%".format(st.watts, st.levelPct)
                else -> "%.1fW \u00B7 %.0f\u00B0C".format(st.watts, st.tempC)
            }
        }
        tile.state = if (st.mode == PowerMode.BYPASS_PPS) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onDestroy() {
        listening = false
        main.removeCallbacks(pollRunnable)
        io.shutdown()
        super.onDestroy()
    }
}
