package com.dualplane.powertile.helper

import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle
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

    private fun writeSystemLadder(key: String, value: Int): Boolean {
        val s1 = runCatching { Settings.System.putInt(contentResolver, key, value) }.getOrDefault(false)
        if (s1 && runCatching { Settings.System.getInt(contentResolver, key, Int.MIN_VALUE) == value }.getOrDefault(false)) {
            return true
        }
        runCatching {
            val extras = Bundle().apply { putString("value", value.toString()) }
            contentResolver.call(Uri.parse("content://settings/system"), "PUT_system", key, extras)
        }
        if (runCatching { Settings.System.getInt(contentResolver, key, Int.MIN_VALUE) == value }.getOrDefault(false)) {
            return true
        }
        runCatching {
            val cv = ContentValues().apply {
                put("name", key)
                put("value", value.toString())
            }
            contentResolver.insert(Settings.System.CONTENT_URI, cv)
        }
        return runCatching { Settings.System.getInt(contentResolver, key, Int.MIN_VALUE) == value }.getOrDefault(false)
    }

    private fun writeGlobalLadder(key: String, value: Int): Boolean {
        val s1 = runCatching { Settings.Global.putInt(contentResolver, key, value) }.getOrDefault(false)
        if (s1 && runCatching { Settings.Global.getInt(contentResolver, key, Int.MIN_VALUE) == value }.getOrDefault(false)) {
            return true
        }
        runCatching {
            val extras = Bundle().apply { putString("value", value.toString()) }
            contentResolver.call(Uri.parse("content://settings/global"), "PUT_global", key, extras)
        }
        if (runCatching { Settings.Global.getInt(contentResolver, key, Int.MIN_VALUE) == value }.getOrDefault(false)) {
            return true
        }
        runCatching {
            val cv = ContentValues().apply {
                put("name", key)
                put("value", value.toString())
            }
            contentResolver.insert(Settings.Global.CONTENT_URI, cv)
        }
        return runCatching { Settings.Global.getInt(contentResolver, key, Int.MIN_VALUE) == value }.getOrDefault(false)
    }

    private val binder = object : IPowerBridge.Stub() {
        override fun ping(): Int {
            if (!verifyCaller()) throw SecurityException("Unauthorized bridge caller")
            return 630
        }

        override fun writeSystemInt(key: String?, value: Int): Boolean {
            if (!verifyCaller()) throw SecurityException("Unauthorized bridge caller")
            if (key == null || key !in allowedSystemKeys) return false
            val token = Binder.clearCallingIdentity()
            return try {
                writeSystemLadder(key, value)
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }

        override fun readSystemInt(key: String?, defaultValue: Int): Int {
            if (!verifyCaller()) throw SecurityException("Unauthorized bridge caller")
            if (key == null || key !in allowedSystemKeys) return defaultValue
            val token = Binder.clearCallingIdentity()
            return try {
                Settings.System.getInt(contentResolver, key, defaultValue)
            } catch (_: Throwable) {
                defaultValue
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }

        override fun writeGlobalInt(key: String?, value: Int): Boolean {
            if (!verifyCaller()) throw SecurityException("Unauthorized bridge caller")
            if (key == null || key !in allowedGlobalKeys) return false
            val token = Binder.clearCallingIdentity()
            return try {
                writeGlobalLadder(key, value)
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }

        override fun readGlobalInt(key: String?, defaultValue: Int): Int {
            if (!verifyCaller()) throw SecurityException("Unauthorized bridge caller")
            if (key == null || key !in allowedGlobalKeys) return defaultValue
            val token = Binder.clearCallingIdentity()
            return try {
                Settings.Global.getInt(contentResolver, key, defaultValue)
            } catch (_: Throwable) {
                defaultValue
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder
}
