package com.dualplane.powertile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings

class PowerKeeperService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val relockTimestamps = ArrayDeque<Long>()

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = enforceLockIfNeeded()
    }

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            enforceLockIfNeeded()
            handler.postDelayed(this, 20_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "PPS Bypass Lock", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
        val notif = buildNotification("PPS Bypass lock active ? monitoring Game Tools")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        contentResolver.registerContentObserver(Settings.System.getUriFor("pass_through"), false, observer)
        handler.postDelayed(watchdogRunnable, 20_000L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        enforceLockIfNeeded()
        return START_STICKY
    }

    private fun enforceLockIfNeeded() {
        if (PowerEngine.getDesiredMode(this) != PowerMode.BYPASS_PPS) { stopSelf(); return }
        val st = PowerEngine.sample(this, autoHealUnplugged = true)
        if (!st.plugged) { stopSelf(); return }
        if (st.passThroughFlag == 0) {
            val now = System.currentTimeMillis()
            while (relockTimestamps.isNotEmpty() && now - relockTimestamps.first() > 60_000L) relockTimestamps.removeFirst()
            if (relockTimestamps.size < 5) {
                relockTimestamps.addLast(now)
                if (PowerEngine.bridge(this).writeSystemInt("pass_through", 1)) {
                    val count = PowerEngine.incrementRelockCount(this)
                    updateNotification("PPS Bypass locked ? %.1fW ? re-locks: %d".format(st.watts, count))
                }
            }
        } else {
            updateNotification("PPS Bypass active ? %.1fW ? %.1f?C".format(st.watts, st.tempC))
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_bypass)
            .setContentTitle("DualPlane PowerTile")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    override fun onDestroy() {
        handler.removeCallbacks(watchdogRunnable)
        runCatching { contentResolver.unregisterContentObserver(observer) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "powertile_bypass_keeper"
        private const val NOTIF_ID = 601
        const val ACTION_STOP = "com.dualplane.powertile.STOP_KEEPER"

        fun sync(context: Context, mode: PowerMode, plugged: Boolean) {
            if (mode == PowerMode.BYPASS_PPS && plugged) {
                runCatching { context.startForegroundService(Intent(context, PowerKeeperService::class.java)) }
            } else {
                runCatching { context.stopService(Intent(context, PowerKeeperService::class.java)) }
            }
        }
    }
}
