package com.dualplane.powertile

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.runtime.Immutable
import kotlin.math.abs

enum class PowerMode(val code: String, val label: String, val shortLabel: String) {
    FAST_45W("SFC", "45W SFC", "45W SFC"),
    BYPASS_PPS("BYPASS", "PPS BYPASS", "BYPASS"),
    ECO_15W("ECO", "15W ECO", "15W ECO")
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
    val voltageV: Float = 0f,
    val currentMa: Float = 0f,
    val watts: Float = 0f,
    val tempC: Float = 0f,
    val miscEvent: Int = 0,
    val pmicBypassConfirmed: Boolean = false,
    val bridgeBackend: BridgeBackend = BridgeBackend.UNAVAILABLE,
    val relockCount: Int = 0,
    val statusLine: String = "STANDBY",
    val conflictWarning: String? = null
)

object PowerEngine {

    private const val PREFS_NAME = "powertile_v6_prefs"
    private const val KEY_DESIRED_MODE = "desired_mode"
    private const val KEY_RELOCK_COUNT = "relock_count"
    private const val MISC_BYPASS_MASK = 0x2000000 or 0x1000000

    @Volatile
    private var bridgeSingleton: PowerBridgeClient? = null

    fun bridge(context: Context): PowerBridgeClient =
        bridgeSingleton ?: synchronized(this) {
            bridgeSingleton ?: PowerBridgeClient(context.applicationContext).also { bridgeSingleton = it }
        }

    fun getDesiredMode(context: Context): PowerMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DESIRED_MODE, PowerMode.FAST_45W.name)
        return runCatching { PowerMode.valueOf(raw ?: PowerMode.FAST_45W.name) }.getOrDefault(PowerMode.FAST_45W)
    }

    fun setDesiredMode(context: Context, mode: PowerMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_DESIRED_MODE, mode.name).apply()
    }

    fun getRelockCount(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_RELOCK_COUNT, 0)

    fun incrementRelockCount(context: Context): Int {
        val next = getRelockCount(context) + 1
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putInt(KEY_RELOCK_COUNT, next).apply()
        return next
    }

    fun resetRelockCount(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putInt(KEY_RELOCK_COUNT, 0).apply()
    }

    fun applyMode(context: Context, mode: PowerMode): Boolean {
        val client = bridge(context)
        setDesiredMode(context, mode)
        val ok = when (mode) {
            PowerMode.FAST_45W -> {
                val p0 = client.writeSystemInt("pass_through", 0)
                val s1 = client.writeSystemInt("super_fast_charging", 1)
                val a1 = client.writeSystemInt("adaptive_fast_charging", 1)
                resetRelockCount(context)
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
                resetRelockCount(context)
                p0
            }
        }
        PowerWidgetProvider.updateAll(context)
        return ok
    }

    fun sample(context: Context, autoHealUnplugged: Boolean = true): PowerState {
        val client = bridge(context)
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (scale > 0) (level * 100) / scale else 0
        val plugged = (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val miscEvent = intent?.getIntExtra("misc_event", 0) ?: 0

        val rawCurrentUa = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val rawMa = if (abs(rawCurrentUa) > 15_000) rawCurrentUa / 1000f else rawCurrentUa.toFloat()
        val signedMa = when {
            !plugged && rawMa > 0f -> -rawMa
            plugged && status == BatteryManager.BATTERY_STATUS_CHARGING && rawMa < 0f -> -rawMa
            else -> rawMa
        }

        val volts = voltageMv / 1000f
        val watts = (volts * signedMa) / 1000f
        val tempC = tempTenths / 10f

        var passThrough = client.readSystemInt("pass_through", 0)
        val sfc = client.readSystemInt("super_fast_charging", 1)
        val afc = client.readSystemInt("adaptive_fast_charging", 1)
        val protectGlobal = client.readGlobalInt("protect_battery", 0)

        if (autoHealUnplugged && !plugged && passThrough == 1) {
            if (client.writeSystemInt("pass_through", 0)) {
                passThrough = 0
                setDesiredMode(context, PowerMode.FAST_45W)
            }
        }

        val pmicConfirmed = ((miscEvent and MISC_BYPASS_MASK) != 0) || (plugged && passThrough == 1 && abs(watts) < 1.25f)
        val activeMode = when {
            passThrough == 1 -> PowerMode.BYPASS_PPS
            sfc == 0 -> PowerMode.ECO_15W
            else -> PowerMode.FAST_45W
        }

        val conflict = when {
            protectGlobal > 0 && passThrough == 1 ->
                "Battery Protection active (protect_battery=$protectGlobal) ? disable for clean PPS bypass."
            passThrough == 1 && plugged && pct <= 20 ->
                "Battery <= 20% ? Samsung PPS bypass hardware floor requires > 20%."
            passThrough == 1 && !plugged ->
                "Plug in a 25W+ USB-PD PPS charger to engage hardware bypass."
            else -> null
        }

        val statusLine = when {
            activeMode == PowerMode.BYPASS_PPS && pmicConfirmed -> "PPS BYPASS VERIFIED"
            activeMode == PowerMode.BYPASS_PPS && plugged -> "PPS HANDSHAKE PENDING"
            activeMode == PowerMode.BYPASS_PPS -> "BYPASS ARMED ? UNPLUGGED"
            activeMode == PowerMode.ECO_15W && plugged -> "15W ECO CHARGING"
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
            voltageV = volts,
            currentMa = signedMa,
            watts = watts,
            tempC = tempC,
            miscEvent = miscEvent,
            pmicBypassConfirmed = pmicConfirmed,
            bridgeBackend = client.activeBackend(),
            relockCount = getRelockCount(context),
            statusLine = statusLine,
            conflictWarning = conflict
        )
    }
}
