package com.dualplane.powertile.helper

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.provider.Settings
import com.dualplane.powertile.bridge.IPowerBridge

class PowerBridgeService : Service() {

    private val allowedSystemKeys = setOf(
        "pass_through",
        "super_fast_charging",
        "adaptive_fast_charging",
        "protect_battery"
    )

    private val allowedGlobalKeys = setOf(
        "protect_battery",
        "battery_protection_threshold",
        "battery_protection_recharge_level"
    )

    private fun verifyCaller(): Boolean {
        val callingUid = Binder.getCallingUid()
        if (callingUid == android.os.Process.myUid()) return true
        val pkgs = packageManager.getPackagesForUid(callingUid) ?: return false
        return pkgs.any { pkg ->
            pkg == "com.dualplane.powertile" &&
                packageManager.checkSignatures(packageName, pkg) == PackageManager.SIGNATURE_MATCH
        }
    }

    private val binder = object : IPowerBridge.Stub() {
        override fun ping(): Int {
            if (!verifyCaller()) throw SecurityException("Unauthorized bridge caller")
            return 600
        }

        override fun writeSystemInt(key: String?, value: Int): Boolean {
            if (!verifyCaller()) throw SecurityException("Unauthorized bridge caller")
            if (key == null || key !in allowedSystemKeys) return false
            return try {
                val ok = Settings.System.putInt(contentResolver, key, value)
                if (!ok) return false
                Settings.System.getInt(contentResolver, key, Int.MIN_VALUE) == value
            } catch (_: Throwable) {
                false
            }
        }

        override fun readSystemInt(key: String?, defaultValue: Int): Int {
            if (!verifyCaller()) throw SecurityException("Unauthorized bridge caller")
            if (key == null || key !in allowedSystemKeys) return defaultValue
            return try {
                Settings.System.getInt(contentResolver, key, defaultValue)
            } catch (_: Throwable) {
                defaultValue
            }
        }

        override fun writeGlobalInt(key: String?, value: Int): Boolean {
            if (!verifyCaller()) throw SecurityException("Unauthorized bridge caller")
            if (key == null || key !in allowedGlobalKeys) return false
            return try {
                val ok = Settings.Global.putInt(contentResolver, key, value)
                if (!ok) return false
                Settings.Global.getInt(contentResolver, key, Int.MIN_VALUE) == value
            } catch (_: Throwable) {
                false
            }
        }

        override fun readGlobalInt(key: String?, defaultValue: Int): Int {
            if (!verifyCaller()) throw SecurityException("Unauthorized bridge caller")
            if (key == null || key !in allowedGlobalKeys) return defaultValue
            return try {
                Settings.Global.getInt(contentResolver, key, defaultValue)
            } catch (_: Throwable) {
                defaultValue
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder
}
