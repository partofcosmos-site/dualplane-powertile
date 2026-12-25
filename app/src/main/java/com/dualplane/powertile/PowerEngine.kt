package com.dualplane.powertile

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.runtime.Immutable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

enum class PowerMode(val code: String, val label: String, val shortLabel: String) {
    FAST_45W("SFC", "45W Fast", "45W SFC"),
    BYPASS_PPS("BYPASS", "PD Bypass", "BYPASS"),
    ECO_15W("ECO", "15W Cool", "15W COOL")
}

@Immutable
data class PowerState(
    val mode: PowerMode = PowerMode.FAST_45W,
    val passThroughFlag: Int = 0,
    val sfcFlag: Int = 1,
    val afcFlag: Int = 1,
    val protectBatteryFlag: Int = 0,
    val levelPct: Int = 0,
    val plugged: Boolean = false,
    val railLabel: String = "ON BATTERY",
    val voltageV: Float = 0f,
    val currentMa: Float = 0f,
    val avgCurrentMa: Float = 0f,
    val watts: Float = 0f,
    val tempC: Float = 0f,
    val miscEvent: Int = 0,
    val pmicBypassConfirmed: Boolean = false,
    val bridgeBackend: BridgeBackend = BridgeBackend.UNAVAILABLE,
    val blockedResets: Int = 0,
    val healCount: Int = 0,
    val antiShiftEnabled: Boolean = true,
    val autoHealEnabled: Boolean = true,
    val restoreOnUnplug: Boolean = true,
    val autoBypassEnabled: Boolean = false,
    val autoBypassPct: Int = 80,
    val hardCapEnabled: Boolean = false,
    val hardCapPct: Int = 90,
    val floorGuardPct: Int = 0,
    val statusLine: String = "STANDBY",
    val conflictWarning: String? = null,
    val hasProtectConflict: Boolean = false
)

object PowerEngine {

    private const val PREFS = "powertile_v6_prefs"
    private const val K_MODE = "desired_mode"
    private const val K_BLOCKED = "gb_blocks"
    private const val K_HEALS = "heal_count"
    private const val K_ANTI_SHIFT = "anti_shift"
    private const val K_AUTO_HEAL = "auto_heal"
    private const val K_RESTORE_UNPLUG = "restore_unplug"
    private const val K_AUTO_BYPASS_EN = "auto_bypass_en"
    private const val K_AUTO_BYPASS_PCT = "auto_bypass_pct"
    private const val K_HARD_CAP_EN = "hard_cap_en"
    private const val K_HARD_CAP_PCT = "hard_cap_pct"
    private const val K_HARD_CAP_LATCH = "hard_cap_latch"
    private const val K_FLOOR_PCT = "floor_guard_pct"
    private const val K_LOG = "engine_log"

    private const val MISC_BYPASS_MASK = 0x2000000 or 0x1000000

    @Volatile
    private var bridgeSingleton: PowerBridgeClient? = null

    fun bridge(context: Context): PowerBridgeClient =
        bridgeSingleton ?: synchronized(this) {
            bridgeSingleton ?: PowerBridgeClient(context.applicationContext).also { bridgeSingleton = it }
        }

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getDesiredMode(c: Context): PowerMode =
        runCatching { PowerMode.valueOf(prefs(c).getString(K_MODE, PowerMode.FAST_45W.name) ?: PowerMode.FAST_45W.name) }
            .getOrDefault(PowerMode.FAST_45W)

    fun setDesiredMode(c: Context, mode: PowerMode) = prefs(c).edit().putString(K_MODE, mode.name).apply()

    fun isAntiShiftEnabled(c: Context): Boolean = prefs(c).getBoolean(K_ANTI_SHIFT, true)
    fun setAntiShiftEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean(K_ANTI_SHIFT, v).apply()

    fun isAutoHealEnabled(c: Context): Boolean = prefs(c).getBoolean(K_AUTO_HEAL, true)
    fun setAutoHealEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean(K_AUTO_HEAL, v).apply()

    fun isRestoreOnUnplug(c: Context): Boolean = prefs(c).getBoolean(K_RESTORE_UNPLUG, true)
    fun setRestoreOnUnplug(c: Context, v: Boolean) = prefs(c).edit().putBoolean(K_RESTORE_UNPLUG, v).apply()

    fun isAutoBypassEnabled(c: Context): Boolean = prefs(c).getBoolean(K_AUTO_BYPASS_EN, false)
    fun setAutoBypassEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean(K_AUTO_BYPASS_EN, v).apply()

    fun getAutoBypassPct(c: Context): Int = prefs(c).getInt(K_AUTO_BYPASS_PCT, 80).coerceIn(30, 95)
    fun setAutoBypassPct(c: Context, pct: Int) = prefs(c).edit().putInt(K_AUTO_BYPASS_PCT, pct.coerceIn(30, 95)).apply()

    fun isHardCapEnabled(c: Context): Boolean = prefs(c).getBoolean(K_HARD_CAP_EN, false)
    fun setHardCapEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean(K_HARD_CAP_EN, v).apply()

    fun getHardCapPct(c: Context): Int = prefs(c).getInt(K_HARD_CAP_PCT, 90).coerceIn(80, 95)
    fun setHardCapPct(c: Context, pct: Int) = prefs(c).edit().putInt(K_HARD_CAP_PCT, pct.coerceIn(80, 95)).apply()

    fun isHardCapLatched(c: Context): Boolean = prefs(c).getBoolean(K_HARD_CAP_LATCH, false)
    fun setHardCapLatched(c: Context, v: Boolean) = prefs(c).edit().putBoolean(K_HARD_CAP_LATCH, v).apply()

    fun getFloorGuardPct(c: Context): Int = prefs(c).getInt(K_FLOOR_PCT, 0).coerceIn(0, 80)
    fun setFloorGuardPct(c: Context, pct: Int) = prefs(c).edit().putInt(K_FLOOR_PCT, pct.coerceIn(0, 80)).apply()

    fun getBlockedResets(c: Context): Int = prefs(c).getInt(K_BLOCKED, 0)
    fun incBlockedResets(c: Context): Int {
        val next = getBlockedResets(c) + 1
        prefs(c).edit().putInt(K_BLOCKED, next).apply()
        return next
    }

    fun getHealCount(c: Context): Int = prefs(c).getInt(K_HEALS, 0)
    fun incHealCount(c: Context): Int {
        val next = getHealCount(c) + 1
        prefs(c).edit().putInt(K_HEALS, next).apply()
        return next
    }

    fun log(c: Context, msg: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "[$ts] $msg"
        val prev = prefs(c).getString(K_LOG, "") ?: ""
        val lines = (if (prev.isBlank()) listOf(line) else prev.lines() + line).takeLast(45)
        prefs(c).edit().putString(K_LOG, lines.joinToString("\n")).apply()
    }

    fun getLog(c: Context): String = prefs(c).getString(K_LOG, "") ?: ""
    fun clearLog(c: Context) = prefs(c).edit().remove(K_LOG).apply()

    fun applyMode(context: Context, mode: PowerMode, reason: String = "ui"): Boolean {
        val client = bridge(context)
        setDesiredMode(context, mode)
        val ok = when (mode) {
            PowerMode.FAST_45W -> {
                val p0 = client.writeSystemInt("pass_through", 0)
                val s1 = client.writeSystemInt("super_fast_charging", 1)
                val a1 = client.writeSystemInt("adaptive_fast_charging", 1)
                setHardCapLatched(context, false)
                p0 && (s1 || a1)
            }
            PowerMode.BYPASS_PPS -> {
                client.writeSystemInt("super_fast_charging", 1)
                client.writeSystemInt("adaptive_fast_charging", 1)
                client.writeSystemInt("pass_through", 1)
            }
            PowerMode.ECO_15W -> {
                val p0 = client.writeSystemInt("pass_through", 0)
                client.writeSystemInt("super_fast_charging", 0)
                client.writeSystemInt("adaptive_fast_charging", 1)
                setHardCapLatched(context, false)
                p0
            }
        }
        log(context, "APPLY ${mode.code} ($reason) \u2192 ${if (ok) "OK" else "FAIL"} via ${client.activeBackend().label}")
        PowerWidgetProvider.updateAll(context)
        return ok
    }

    fun runSelfTest(context: Context): String {
        val client = bridge(context)
        val backend = client.activeBackend()
        val orig = client.readSystemInt("pass_through", 0)
        val flip = if (orig == 1) 0 else 1
        val w1 = client.writeSystemInt("pass_through", flip)
        val rb1 = client.readSystemInt("pass_through", -1)
        val w2 = client.writeSystemInt("pass_through", orig)
        val rb2 = client.readSystemInt("pass_through", -1)
        val pass = w1 && rb1 == flip && w2 && rb2 == orig
        val summary = "SELF-TEST ${if (pass) "PASS" else "FAIL"} \u00B7 ${backend.label} \u00B7 $orig\u2192$rb1\u2192$rb2"
        log(context, summary)
        return summary
    }

    fun sample(context: Context, autoHealUnplugged: Boolean = true): PowerState {
        val client = bridge(context)
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (scale > 0) (level * 100) / scale else 0
        val pluggedRaw = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val plugged = pluggedRaw != 0
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val miscEvent = intent?.getIntExtra("misc_event", 0) ?: 0

        val rawNowUa = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val rawAvgUa = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        val nowMaRaw = if (abs(rawNowUa) > 15_000) rawNowUa / 1000f else rawNowUa.toFloat()
        val avgMaRaw = if (abs(rawAvgUa) > 15_000) rawAvgUa / 1000f else rawAvgUa.toFloat()

        val signedMa = when {
            !plugged && nowMaRaw > 0f -> -nowMaRaw
            plugged && status == BatteryManager.BATTERY_STATUS_CHARGING && nowMaRaw < 0f -> -nowMaRaw
            else -> nowMaRaw
        }
        val signedAvgMa = when {
            !plugged && avgMaRaw > 0f -> -avgMaRaw
            plugged && status == BatteryManager.BATTERY_STATUS_CHARGING && avgMaRaw < 0f -> -avgMaRaw
            else -> avgMaRaw
        }

        val volts = voltageMv / 1000f
        val watts = (volts * signedMa) / 1000f
        val tempC = tempTenths / 10f

        var passThrough = client.readSystemInt("pass_through", 0)
        val sfc = client.readSystemInt("super_fast_charging", 1)
        val afc = client.readSystemInt("adaptive_fast_charging", 1)
        val protectGlobal = client.readGlobalInt("protect_battery", 0)

        if (autoHealUnplugged && isRestoreOnUnplug(context) && !plugged && passThrough == 1) {
            if (client.writeSystemInt("pass_through", 0)) {
                passThrough = 0
                setDesiredMode(context, PowerMode.FAST_45W)
                log(context, "AUTO-HEAL unplugged stale pass_through=1 \u2192 0")
            }
        }

        val pmicConfirmed = ((miscEvent and MISC_BYPASS_MASK) != 0) || (plugged && passThrough == 1 && abs(watts) < 1.25f)
        val activeMode = when {
            passThrough == 1 -> PowerMode.BYPASS_PPS
            sfc == 0 -> PowerMode.ECO_15W
            else -> PowerMode.FAST_45W
        }

        val railLabel = when {
            !plugged -> "ON BATTERY"
            activeMode == PowerMode.BYPASS_PPS && pmicConfirmed -> "PD PPS BYPASS"
            watts >= 28f -> "45W PPS"
            watts >= 18f -> "25W PPS"
            watts >= 9f -> "15W AFC"
            else -> "WIRED USB"
        }

        val hasProtectConflict = protectGlobal > 0 && passThrough == 1
        val conflict = when {
            hasProtectConflict ->
                "Samsung Battery Protection is ON (level $protectGlobal) \u2014 may interfere with PPS bypass."
            passThrough == 1 && plugged && pct <= 20 ->
                "Battery at $pct% \u2014 Samsung PPS bypass requires > 20% charge."
            passThrough == 1 && !plugged ->
                "Connect a 25W+ USB-PD PPS charger to engage hardware bypass."
            else -> null
        }

        val statusLine = when {
            activeMode == PowerMode.BYPASS_PPS && pmicConfirmed -> "PMIC VERIFIED \u00B7 BYPASS LOCKED"
            activeMode == PowerMode.BYPASS_PPS && plugged -> "PPS HANDSHAKE PENDING"
            activeMode == PowerMode.BYPASS_PPS -> "BYPASS ARMED \u00B7 UNPLUGGED"
            activeMode == PowerMode.ECO_15W && plugged -> "15W COOL CHARGING"
            plugged -> "45W SUPER FAST CHARGING"
            else -> "BATTERY DISCHARGE"
        }

        return PowerState(
            mode = activeMode,
            passThroughFlag = passThrough,
            sfcFlag = sfc,
            afcFlag = afc,
            protectBatteryFlag = protectGlobal,
            levelPct = pct,
            plugged = plugged,
            railLabel = railLabel,
            voltageV = volts,
            currentMa = signedMa,
            avgCurrentMa = signedAvgMa,
            watts = watts,
            tempC = tempC,
            miscEvent = miscEvent,
            pmicBypassConfirmed = pmicConfirmed,
            bridgeBackend = client.activeBackend(),
            blockedResets = getBlockedResets(context),
            healCount = getHealCount(context),
            antiShiftEnabled = isAntiShiftEnabled(context),
            autoHealEnabled = isAutoHealEnabled(context),
            restoreOnUnplug = isRestoreOnUnplug(context),
            autoBypassEnabled = isAutoBypassEnabled(context),
            autoBypassPct = getAutoBypassPct(context),
            hardCapEnabled = isHardCapEnabled(context),
            hardCapPct = getHardCapPct(context),
            floorGuardPct = getFloorGuardPct(context),
            statusLine = statusLine,
            conflictWarning = conflict,
            hasProtectConflict = hasProtectConflict
        )
    }
}
