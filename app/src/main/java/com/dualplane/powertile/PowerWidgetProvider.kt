package com.dualplane.powertile

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.util.concurrent.Executors

class PowerWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        io.execute {
            try {
                val st = PowerEngine.sample(context, autoHealUnplugged = true)
                for (id in appWidgetIds) appWidgetManager.updateAppWidget(id, buildViews(context, st))
            } finally {
                pending.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE) {
            val pending = goAsync()
            io.execute {
                try {
                    val cur = PowerEngine.sample(context, autoHealUnplugged = false)
                    val next = if (cur.mode == PowerMode.BYPASS_PPS) PowerMode.FAST_45W else PowerMode.BYPASS_PPS
                    PowerEngine.applyMode(context, next, "widget")
                    PowerKeeperService.sync(context, next, cur.plugged)
                    updateAllSync(context)
                } finally {
                    pending.finish()
                }
            }
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.dualplane.powertile.ACTION_WIDGET_TOGGLE"
        private val io = Executors.newSingleThreadExecutor()

        fun updateAll(context: Context) {
            io.execute { updateAllSync(context) }
        }

        private fun updateAllSync(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, PowerWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val st = PowerEngine.sample(context, autoHealUnplugged = false)
            for (id in ids) mgr.updateAppWidget(id, buildViews(context, st))
        }

        private fun buildViews(context: Context, st: PowerState): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_powertile)
            views.setTextViewText(R.id.widget_watts, "%.1f W \u00B7 %d%%".format(st.watts, st.levelPct))
            val statusTag = when {
                st.thermalShieldActive -> "THERMAL"
                st.weakAdapterDrain -> "WEAK"
                st.stageBActive -> "STAGE B"
                else -> st.mode.shortLabel
            }
            views.setTextViewText(R.id.widget_status, "%s \u00B7 %.1f\u00B0C".format(statusTag, st.tempC))
            views.setTextViewText(R.id.widget_toggle_btn, if (st.mode == PowerMode.BYPASS_PPS) "45W SFC" else "BYPASS")
            views.setTextColor(R.id.widget_toggle_btn, if (st.mode == PowerMode.BYPASS_PPS) 0xFFFF5500.toInt() else 0xFF00E575.toInt())

            val openPi = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            views.setOnClickPendingIntent(R.id.widget_root, openPi)

            val togglePi = PendingIntent.getBroadcast(context, 2, Intent(context, PowerWidgetProvider::class.java).setAction(ACTION_TOGGLE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePi)
            return views
        }
    }
}
