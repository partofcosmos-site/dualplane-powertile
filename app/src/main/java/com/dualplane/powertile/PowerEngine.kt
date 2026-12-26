package com.dualplane.powertile

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService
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
    val hasProtectConflict: Boolean = false,
    val stageBEnabled: Boolean = true,
    val stageBActive: Boolean = false,
    val thermalShieldEnabled: Boolean = false,
    val thermalShieldActive: Boolean = false,
    val chargeCounterFlat: Boolean = false,
    val weakAdapterDrain: Boolean = false,
    val stillChargingDesync: Boolean = false,
    val hasWriteSecureSettings: Boolean = false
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
    private const val K_STAGE_B_EN = "stage_b_en"
    private const val K_STAGE_B_ACTIVE = "stage_b_active"
    private const val K_SNAP_SAVED = "stage_b_snap_saved"
    private const val K_SNAP_PB = "stage_b_snap_pb"
    private const val K_SNAP_BPT = "stage_b_snap_bpt"
    private const val K_THERMAL_EN = "thermal_shield_en"
    private const val K_THERMAL_ACTIVE = "thermal_shield_active"
    private const val K_LOG = "engine_log"

    @Volatile
    var lastSelfWriteMs: Long = 0L

    private val ccSamples = ArrayDeque<Pair<Long, Int>>()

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

    fun isStageBEnabled(c: Context): Boolean = prefs(c).getBoolean(K_STAGE_B_EN, true)
    fun setStageBEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean(K_STAGE_B_EN, v).apply()
    fun isStageBActive(c: Context): Boolean = prefs(c).getBoolean(K_STAGE_B_ACTIVE, false)
    fun isThermalShieldEnabled(c: Context): Boolean = prefs(c).getBoolean(K_THERMAL_EN, false)
    fun setThermalShieldEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean(K_THERMAL_EN, v).apply()
    fun isThermalShieldActive(c: Context): Boolean = prefs(c).getBoolean(K_THERMAL_ACTIVE, false)
    fun setThermalShieldActive(c: Context, v: Boolean) = prefs(c).edit().putBoolean(K_THERMAL_ACTIVE, v).apply()

    fun markSelfWrite() {
        lastSelfWriteMs = System.currentTimeMillis()
    }

    fun activateStageB(context: Context, levelPct: Int, reason: String): Boolean {
        val client = bridge(context)
        val p = prefs(context)
        if (!p.getBoolean(K_SNAP_SAVED, false)) {
            val origPb = client.readGlobalInt("protect_battery", 0)
            val origBpt = client.readGlobalInt("battery_protection_threshold", 80)
            p.edit()
                .putBoolean(K_SNAP_SAVED, true)
                .putInt(K_SNAP_PB, origPb)
                .putInt(K_SNAP_BPT, origBpt)
                .apply()
        }
        val targetThreshold = levelPct.coerceIn(25, 95)
        markSelfWrite()
        val okPb = client.writeGlobalInt("protect_battery", 1)
        val okBpt = client.writeGlobalInt("battery_protection_threshold", targetThreshold)
        val ok = okPb && okBpt
        if (ok) {
            p.edit().putBoolean(K_STAGE_B_ACTIVE, true).apply()
        }
        log(context, "STAGE-B ($reason) threshold=$targetThreshold% \u2192 ${if (ok) "OK" else "FAIL (need WSS)"}")
        return ok
    }

    fun deactivateStageBIfSnapshotted(context: Context, reason: String = "restore") {
        val p = prefs(context)
        if (!p.getBoolean(K_SNAP_SAVED, false) && !p.getBoolean(K_STAGE_B_ACTIVE, false)) return
        val client = bridge(context)
        val origPb = p.getInt(K_SNAP_PB, 0)
        val origBpt = p.getInt(K_SNAP_BPT, 80)
        markSelfWrite()
        client.writeGlobalInt("protect_battery", origPb)
        client.writeGlobalInt("battery_protection_threshold", origBpt)
        p.edit()
            .putBoolean(K_STAGE_B_ACTIVE, false)
            .putBoolean(K_SNAP_SAVED, false)
            .apply()
        log(context, "STAGE-B RESTORE ($reason) pb=$origPb bpt=$origBpt%")
    }

    private fun recordChargeCounterAndCheckFlat(nowMs: Long, chargeCounterUah: Int, signedMa: Float): Boolean {
        if (chargeCounterUah <= 0) return false
        synchronized(ccSamples) {
            ccSamples.addLast(nowMs to chargeCounterUah)
            while (ccSamples.size > 60 || (ccSamples.isNotEmpty() && nowMs - ccSamples.first().first > 300_000L)) {
                ccSamples.removeFirst()
            }
            val first = ccSamples.firstOrNull() ?: return false
            val dtSec = (nowMs - first.first) / 1000.0
            if (dtSec < 60.0) return false
            val deltaUah = chargeCounterUah - first.second
            val impliedMa = (deltaUah * 3.6) / dtSec
            return kotlin.math.abs(impliedMa) <= 85.0 && kotlin.math.abs(signedMa) <= 120f
        }
    }

    fun getLog(c: Context): String = prefs(c).getString(K_LOG, "") ?: ""
    fun clearLog(c: Context) = prefs(c).edit().remove(K_LOG).apply()

    fun applyMode(context: Context, mode: PowerMode, reason: String = "ui"): Boolean {
        val client = bridge(context)
        setDesiredMode(context, mode)
        val ok = when (mode) {
            PowerMode.FAST_45W -> {
                markSelfWrite()
                deactivateStageBIfSnapshotted(context, reason)
                setThermalShieldActive(context, false)
                val p0 = client.writeSystemInt("pass_through", 0)
                val s1 = client.writeSystemInt("super_fast_charging", 1)
                val a1 = client.writeSystemInt("adaptive_fast_charging", 1)
                setHardCapLatched(context, false)
                p0 && (s1 || a1)
            }
            PowerMode.BYPASS_PPS -> {
                markSelfWrite()
                val prevSfc = client.readSystemInt("super_fast_charging", 1)
                val prevAfc = client.readSystemInt("adaptive_fast_charging", 1)
                if (prevSfc == 0) client.writeSystemInt("super_fast_charging", 1)
                if (prevAfc == 0) client.writeSystemInt("adaptive_fast_charging", 1)
                if (prevSfc == 0 || prevAfc == 0) {
                    runCatching { Thread.sleep(450L) }
                }
                markSelfWrite()
                client.writeSystemInt("pass_through", 1)
            }
            PowerMode.ECO_15W -> {
                markSelfWrite()
                deactivateStageBIfSnapshotted(context, reason)
                setThermalShieldActive(context, false)
                val p0 = client.writeSystemInt("pass_through", 0)
                client.writeSystemInt("super_fast_charging", 0)
                client.writeSystemInt("adaptive_fast_charging", 1)
                setHardCapLatched(context, false)
                p0
            }
        }
        log(context, "APPLY ${mode.code} ($reason) \u2192 ${if (ok) "OK" else "FAIL"} via ${client.activeBackend().label}")
        PowerWidgetProvider.updateAll(context)
        runCatching { TileService.requestListeningState(context, ComponentName(context, PowerModeTileService::class.java)) }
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

        if (autoHealUnplugged && isRestoreOnUnplug(context) && !plugged && (passThrough == 1 || isStageBActive(context))) {
            markSelfWrite()
            deactivateStageBIfSnapshotted(context, "unplug-autoheal")
            if (passThrough == 1 && client.writeSystemInt("pass_through", 0)) {
                passThrough = 0
                setDesiredMode(context, PowerMode.FAST_45W)
                log(context, "AUTO-HEAL unplugged stale pass_through=1 \u2192 0")
            }
        }

        val stageBActive = isStageBActive(context) && plugged
        val chargeCounterUah = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val ccFlat = if (plugged) recordChargeCounterAndCheckFlat(System.currentTimeMillis(), chargeCounterUah, signedMa) else false
        val weakAdapterDrain = plugged && passThrough == 1 && signedMa < -300f
        val stillChargingDesync = plugged && passThrough == 1 && signedMa > 80f && !stageBActive
        val hasWss = client.hasWriteSecureSettings()

        val pmicConfirmed = ((miscEvent and MISC_BYPASS_MASK) != 0) ||
            (plugged && passThrough == 1 && pct >= 20 && abs(signedMa) < 300f) ||
            (stageBActive && abs(signedMa) < 120f) ||
            (plugged && passThrough == 1 && ccFlat)

        val activeMode = when {
            passThrough == 1 || stageBActive -> PowerMode.BYPASS_PPS
            sfc == 0 -> PowerMode.ECO_15W
            else -> PowerMode.FAST_45W
        }

        val railLabel = when {
            !plugged -> "ON BATTERY"
            stageBActive -> "STAGE B HOLD"
            activeMode == PowerMode.BYPASS_PPS && pmicConfirmed -> "STAGE A PPS"
            watts >= 28f -> "45W PPS"
            watts >= 18f -> "25W PPS"
            watts >= 9f -> "15W AFC"
            else -> "WIRED USB"
        }

        val hasProtectConflict = protectGlobal > 0 && passThrough == 1 && !stageBActive
        val thermalEn = isThermalShieldEnabled(context)
        val thermalAct = isThermalShieldActive(context)
        val conflict = when {
            plugged && thermalEn && tempC >= 45.0f ->
                "Thermal Shield CRITICAL (%.1f\u00B0C) \u2014 holding bypass.".format(tempC)
            plugged && thermalEn && tempC >= 43.0f ->
                "Thermal Shield WARNING (%.1f\u00B0C) \u2014 approaching 45\u00B0C cutoff.".format(tempC)
            weakAdapterDrain ->
                "Weak adapter drain (%.0f mA) \u2014 charger cannot sustain load; rekick paused.".format(signedMa)
            hasProtectConflict ->
                "Samsung Battery Protection is ON (level $protectGlobal) \u2014 may interfere with Stage A PPS bypass."
            passThrough == 1 && plugged && pct <= 20 ->
                "Battery at $pct% \u2014 Samsung PPS bypass requires > 20% charge."
            passThrough == 1 && !plugged ->
                "Connect a USB-PD PPS or standard charger to engage dual-stage bypass."
            else -> null
        }

        val statusLine = when {
            stageBActive && abs(signedMa) < 120f -> "STAGE B VERIFIED \u00B7 ALL-CHARGER HOLD"
            stageBActive -> "STAGE B ACTIVE \u00B7 SETTLING"
            activeMode == PowerMode.BYPASS_PPS && weakAdapterDrain -> "WEAK ADAPTER \u00B7 DRAINING"
            activeMode == PowerMode.BYPASS_PPS && pmicConfirmed && ccFlat -> "PMIC + CC-FLAT \u00B7 BYPASS LOCKED"
            activeMode == PowerMode.BYPASS_PPS && pmicConfirmed -> "STAGE A VERIFIED \u00B7 PPS LOCKED"
            activeMode == PowerMode.BYPASS_PPS && stillChargingDesync -> "DESYNC (+%.0f mA) \u00B7 ESCALATING".format(signedMa)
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
            hasProtectConflict = hasProtectConflict,
            stageBEnabled = isStageBEnabled(context),
            stageBActive = stageBActive,
            thermalShieldEnabled = thermalEn,
            thermalShieldActive = thermalAct,
            chargeCounterFlat = ccFlat,
            weakAdapterDrain = weakAdapterDrain,
            stillChargingDesync = stillChargingDesync,
            hasWriteSecureSettings = hasWss
        )
    }
}
