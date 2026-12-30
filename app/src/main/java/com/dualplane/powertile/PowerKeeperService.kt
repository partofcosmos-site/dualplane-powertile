package com.dualplane.powertile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings

class PowerKeeperService : Service() {

    private lateinit var workerThread: HandlerThread
    private lateinit var workerHandler: Handler
    private val relockTimestamps = ArrayDeque<Long>()
    private var lastHealAtMs = 0L
    private var unpluggedSinceMs = 0L
    private var wiredWakeLock: PowerManager.WakeLock? = null
    private var inputManager: InputManager? = null

    private fun updateWiredWakeLock(plugged: Boolean) {
        if (plugged) {
            if (wiredWakeLock == null) {
                val pm = getSystemService(PowerManager::class.java)
                wiredWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PowerTile:WiredGuard").apply {
                    setReferenceCounted(false)
                }
            }
            if (wiredWakeLock?.isHeld == false) {
                runCatching { wiredWakeLock?.acquire(60 * 60 * 1000L) }
            }
        } else {
            if (wiredWakeLock?.isHeld == true) {
                runCatching { wiredWakeLock?.release() }
            }
        }
    }

    private lateinit var observer: ContentObserver

    private val inputDeviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) {
            workerHandler.post { runCatching { SPenKeyboardArbiter.reconcile(this@PowerKeeperService) } }
        }
        override fun onInputDeviceRemoved(deviceId: Int) {
            workerHandler.post { runCatching { SPenKeyboardArbiter.reconcile(this@PowerKeeperService) } }
        }
        override fun onInputDeviceChanged(deviceId: Int) {
            workerHandler.post { runCatching { SPenKeyboardArbiter.reconcile(this@PowerKeeperService) } }
        }
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            workerHandler.post { evaluate("power-event") }
            workerHandler.postDelayed({ evaluate("power-debounce") }, 3200L)
        }
    }

    private val a11yWatcher = object : Runnable {
        override fun run() {
            runCatching { A11yOnDemandEngine.tickAutoArm(this@PowerKeeperService) }
            workerHandler.postDelayed(this, 3_000L)
        }
    }

    private val watchdog = object : Runnable {
        override fun run() {
            evaluate("watchdog")
            workerHandler.postDelayed(this, 15_000L)
        }
    }

    private fun isNotifPopupGuardActive(): Boolean {
        return NotifPopupPrefs.getMode(this) != NotifOpenMode.OFF &&
            NotifPopupEngine.isNotificationListenerEnabled(this)
    }

    private fun shouldStayAliveForArbiters(): Boolean {
        return A11yOnDemandEngine.isAutoArmEnabled(this) ||
            SPenKeyboardArbiter.isAutoMode(this) ||
            isNotifPopupGuardActive()
    }

    private fun buildArbiterStatusText(suffix: String): String {
        val parts = ArrayList<String>(3)
        if (isNotifPopupGuardActive()) {
            parts.add("Notif Pop-Up (${NotifPopupPrefs.getMode(this).shortLabel})")
        }
        if (A11yOnDemandEngine.isAutoArmEnabled(this)) {
            parts.add("DeX A11y")
        }
        if (SPenKeyboardArbiter.isAutoMode(this)) {
            parts.add(if (SPenKeyboardArbiter.isStylusHandwritingOn(this)) "S Pen Write" else "Type Guard")
        }
        val label = if (parts.isEmpty()) "PowerTile guard" else parts.joinToString(" · ")
        return "$label · $suffix"
    }

    override fun onCreate() {
        super.onCreate()
        workerThread = HandlerThread("PowerKeeperWorker").apply { start() }
        workerHandler = Handler(workerThread.looper)

        observer = object : ContentObserver(workerHandler) {
            override fun onChange(selfChange: Boolean) {
                if (PowerEngine.isAntiShiftEnabled(this@PowerKeeperService)) {
                    evaluate("observer")
                }
            }
        }

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "PowerTile Keeper", NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) }
        )
        val notif = buildNotification(buildArbiterStatusText("active"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        contentResolver.registerContentObserver(Settings.System.getUriFor("pass_through"), false, observer)
        val pFilter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        runCatching { registerReceiver(powerReceiver, pFilter) }
        inputManager = getSystemService(InputManager::class.java)
        runCatching { inputManager?.registerInputDeviceListener(inputDeviceListener, workerHandler) }
        workerHandler.post { runCatching { SPenKeyboardArbiter.reconcile(this@PowerKeeperService) } }
        workerHandler.postDelayed(watchdog, 15_000L)
        workerHandler.postDelayed(a11yWatcher, 3_000L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_OFF_PULSE) {
            workerHandler.post { runOffReleasePulse() }
            return START_NOT_STICKY
        }
        workerHandler.post { evaluate("start") }
        return START_STICKY
    }

    private fun evaluate(source: String) {
        val st = PowerEngine.sample(this, autoHealUnplugged = false)
        val now = System.currentTimeMillis()

        updateWiredWakeLock(st.plugged)

        // 3s PPS disconnect debounce before restoring 45W + Stage B snapshot on unplug
        if (!st.plugged) {
            if (unpluggedSinceMs == 0L) unpluggedSinceMs = now
            if (PowerEngine.isRestoreOnUnplug(this) && now - unpluggedSinceMs >= 3000L) {
                if (st.passThroughFlag == 1 || PowerEngine.isStageBActive(this)) {
                    PowerEngine.applyMode(this, PowerMode.FAST_45W, "unplug-restore")
                }
                if (!shouldStayAliveForArbiters()) {
                    stopSelf()
                } else {
                    updateNotification(buildArbiterStatusText("battery"))
                }
            } else if (shouldStayAliveForArbiters()) {
                updateNotification(buildArbiterStatusText("battery"))
            }
            return
        } else {
            unpluggedSinceMs = 0L
        }

        // Opt-in Thermal Shield (45.0C auto-engage, 44.5C release hysteresis)
        if (PowerEngine.isThermalShieldEnabled(this)) {
            if (st.tempC >= 45.0f && st.levelPct > 20) {
                if (!PowerEngine.isThermalShieldActive(this) || st.passThroughFlag == 0) {
                    PowerEngine.setThermalShieldActive(this, true)
                    PowerEngine.applyMode(this, PowerMode.BYPASS_PPS, "thermal-%.1fC".format(st.tempC))
                }
            } else if (PowerEngine.isThermalShieldActive(this) && st.tempC <= 44.5f) {
                PowerEngine.setThermalShieldActive(this, false)
                PowerEngine.log(this, "THERMAL SHIELD cooled (%.1f\u00B0C)".format(st.tempC))
            }
        }

        // Automation: Auto-bypass at threshold & Hard charge ceiling
        if (PowerEngine.isHardCapEnabled(this) && st.levelPct >= PowerEngine.getHardCapPct(this)) {
            if (!PowerEngine.isHardCapLatched(this) || st.passThroughFlag == 0) {
                PowerEngine.setHardCapLatched(this, true)
                PowerEngine.applyMode(this, PowerMode.BYPASS_PPS, "hard-cap-${st.levelPct}%")
            }
        } else if (PowerEngine.isAutoBypassEnabled(this) && st.levelPct >= PowerEngine.getAutoBypassPct(this)) {
            if (st.passThroughFlag == 0) {
                PowerEngine.applyMode(this, PowerMode.BYPASS_PPS, "auto-bypass-${st.levelPct}%")
            }
        }

        val desired = PowerEngine.getDesiredMode(this)
        if (desired != PowerMode.BYPASS_PPS && !PowerEngine.isAutoBypassEnabled(this) && !PowerEngine.isHardCapEnabled(this)) {
            if (!shouldStayAliveForArbiters()) {
                stopSelf()
            } else {
                updateNotification(buildArbiterStatusText("%d%%".format(st.levelPct)))
            }
            return
        }

        // Anti-shift lock against ~19s One UI / Game Tools resets
        if (desired == PowerMode.BYPASS_PPS && st.passThroughFlag == 0 && PowerEngine.isAntiShiftEnabled(this)) {
            while (relockTimestamps.isNotEmpty() && now - relockTimestamps.first() > 60_000L) {
                relockTimestamps.removeFirst()
            }
            if (relockTimestamps.size < 5) {
                relockTimestamps.addLast(now)
                PowerEngine.markSelfWrite()
                if (PowerEngine.bridge(this).writeSystemInt("pass_through", 1)) {
                    val count = PowerEngine.incBlockedResets(this)
                    PowerEngine.log(this, "ANTI-SHIFT blocked reset #$count ($source)")
                    updateNotification("Bypass locked \u00B7 %.1fW \u00B7 blocked: %d".format(st.watts, count))
                    return
                }
            }
        }

        // Separate Weak-Adapter drain (<-300mA -> NEVER false-rekick) from Still-Charging desync (>+80mA)
        if (desired == PowerMode.BYPASS_PPS && st.weakAdapterDrain) {
            updateNotification("Weak adapter (%.0f mA) \u00B7 %.1f\u00B0C \u00B7 %d%%".format(st.currentMa, st.tempC, st.levelPct))
            return
        }
        if (desired == PowerMode.BYPASS_PPS && st.stillChargingDesync && PowerEngine.isAutoHealEnabled(this) && (now - lastHealAtMs > 25_000L)) {
            lastHealAtMs = now
            if (PowerEngine.isStageBEnabled(this) && st.hasWriteSecureSettings && !st.stageBActive && st.levelPct >= 25) {
                PowerEngine.activateStageB(this, st.levelPct, "desync-escalate")
            }
            runToggleHeal()
            return
        }

        val tag = when {
            st.thermalShieldActive -> "Thermal Shield"
            st.weakAdapterDrain -> "Weak Adapter"
            st.stageBActive -> "Stage B Hold"
            else -> st.mode.shortLabel
        }
        updateNotification("%s \u00B7 %.1fW \u00B7 %.1f\u00B0C \u00B7 %d%%".format(tag, st.watts, st.tempC, st.levelPct))
        PowerWidgetProvider.updateAll(this)
    }

    private fun runToggleHeal() {
        PowerEngine.log(this, "PMIC AUTO-HEAL start (0 \u2192 4s \u2192 1)")
        PowerEngine.markSelfWrite()
        PowerEngine.bridge(this).writeSystemInt("pass_through", 0)
        workerHandler.postDelayed({
            if (PowerEngine.getDesiredMode(this) == PowerMode.BYPASS_PPS) {
                PowerEngine.markSelfWrite()
                if (PowerEngine.bridge(this).writeSystemInt("pass_through", 1)) {
                    val heals = PowerEngine.incHealCount(this)
                    PowerEngine.log(this, "PMIC AUTO-HEAL complete (#$heals)")
                }
            }
        }, 4000L)
    }

    private fun runOffReleasePulse() {
        PowerEngine.log(this, "OFF-RELEASE pulse (1 \u2192 6s \u2192 0)")
        PowerEngine.markSelfWrite()
        PowerEngine.bridge(this).writeSystemInt("pass_through", 1)
        workerHandler.postDelayed({
            PowerEngine.applyMode(this, PowerMode.FAST_45W, "off-release-done")
            if (!shouldStayAliveForArbiters()) stopSelf()
        }, 6000L)
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_bypass)
            .setContentTitle("DualPlane PowerTile")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    override fun onDestroy() {
        workerHandler.removeCallbacksAndMessages(null)
        runCatching { contentResolver.unregisterContentObserver(observer) }
        runCatching { unregisterReceiver(powerReceiver) }
        runCatching { inputManager?.unregisterInputDeviceListener(inputDeviceListener) }
        updateWiredWakeLock(false)
        workerThread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "powertile_bypass_keeper"
        private const val NOTIF_ID = 601
        const val ACTION_STOP = "com.dualplane.powertile.STOP_KEEPER"
        const val ACTION_OFF_PULSE = "com.dualplane.powertile.OFF_PULSE"

        fun sync(context: Context, mode: PowerMode, plugged: Boolean) {
            val notifPopupActive = NotifPopupPrefs.getMode(context) != NotifOpenMode.OFF &&
                NotifPopupEngine.isNotificationListenerEnabled(context)
            val needKeeper = A11yOnDemandEngine.isAutoArmEnabled(context) ||
                SPenKeyboardArbiter.isAutoMode(context) ||
                notifPopupActive ||
                (plugged && (
                    mode == PowerMode.BYPASS_PPS ||
                        PowerEngine.isAutoBypassEnabled(context) ||
                        PowerEngine.isHardCapEnabled(context) ||
                        PowerEngine.isThermalShieldEnabled(context)
                    ))
            if (needKeeper) {
                runCatching { context.startForegroundService(Intent(context, PowerKeeperService::class.java)) }
            } else {
                runCatching { context.stopService(Intent(context, PowerKeeperService::class.java)) }
            }
        }

        fun ensureRunningForNotifPopup(context: Context) {
            val appCtx = context.applicationContext
            val active = NotifPopupPrefs.getMode(appCtx) != NotifOpenMode.OFF &&
                NotifPopupEngine.isNotificationListenerEnabled(appCtx)
            if (active) {
                runCatching { appCtx.startForegroundService(Intent(appCtx, PowerKeeperService::class.java)) }
            } else {
                val needOther = A11yOnDemandEngine.isAutoArmEnabled(appCtx) ||
                    SPenKeyboardArbiter.isAutoMode(appCtx) ||
                    PowerEngine.getDesiredMode(appCtx) == PowerMode.BYPASS_PPS ||
                    PowerEngine.isAutoBypassEnabled(appCtx) ||
                    PowerEngine.isHardCapEnabled(appCtx) ||
                    PowerEngine.isThermalShieldEnabled(appCtx)
                if (!needOther) {
                    runCatching { appCtx.stopService(Intent(appCtx, PowerKeeperService::class.java)) }
                }
            }
        }
    }
}
