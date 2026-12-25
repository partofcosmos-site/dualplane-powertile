package com.dualplane.powertile

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class PowerWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val st = PowerEngine.sample(context, autoHealUnplugged = true)
        for (id in appWidgetIds) appWidgetManager.updateAppWidget(id, buildViews(context, st))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE) {
            val cur = PowerEngine.sample(context, autoHealUnplugged = false)
            val next = if (cur.mode == PowerMode.BYPASS_PPS) PowerMode.FAST_45W else PowerMode.BYPASS_PPS
            PowerEngine.applyMode(context, next)
            PowerKeeperService.sync(context, next, cur.plugged)
            updateAll(context)
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.dualplane.powertile.ACTION_WIDGET_TOGGLE"

        fun updateAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, PowerWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val st = PowerEngine.sample(context, autoHealUnplugged = false)
            for (id in ids) mgr.updateAppWidget(id, buildViews(context, st))
        }

        private fun buildViews(context: Context, st: PowerState): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_powertile)
            views.setTextViewText(R.id.widget_watts, "%.1f W".format(st.watts))
            views.setTextViewText(R.id.widget_status, "%s ? %.1f?C".format(st.mode.shortLabel, st.tempC))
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
