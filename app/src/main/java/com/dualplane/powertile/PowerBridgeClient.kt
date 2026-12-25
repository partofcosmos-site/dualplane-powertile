package com.dualplane.powertile

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.provider.Settings
import com.dualplane.powertile.bridge.IPowerBridge
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

enum class BridgeBackend(val label: String) {
    HELPER_AIDL("HELPER v600"),
    DIRECT_SYSTEM("DIRECT SYS"),
    UNAVAILABLE("NO BRIDGE")
}

class PowerBridgeClient(private val context: Context) {

    private val bridgeRef = AtomicReference<IPowerBridge?>(null)

    fun isHelperInstalled(): Boolean = try {
        context.packageManager.getPackageInfo("com.dualplane.powertile.helper", 0)
        true
    } catch (_: PackageManager.NameNotFoundException) { false }

    fun ensureBound(timeoutMs: Long = 1200L): Boolean {
        if (bridgeRef.get()?.asBinder()?.isBinderAlive == true) return true
        if (!isHelperInstalled()) return false

        val latch = CountDownLatch(1)
        val tempConn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                bridgeRef.set(IPowerBridge.Stub.asInterface(service))
                latch.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                bridgeRef.set(null)
            }
        }
        return try {
            val intent = Intent("com.dualplane.powertile.action.BIND_BRIDGE").apply {
                setPackage("com.dualplane.powertile.helper")
            }
            if (context.applicationContext.bindService(intent, tempConn, Context.BIND_AUTO_CREATE)) {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            }
            bridgeRef.get()?.asBinder()?.isBinderAlive == true
        } catch (_: Throwable) { false }
    }

    fun activeBackend(): BridgeBackend {
        if (ensureBound(400L)) {
            if (runCatching { bridgeRef.get()?.ping() == 600 }.getOrDefault(false)) return BridgeBackend.HELPER_AIDL
        }
        return if (Settings.System.canWrite(context)) BridgeBackend.DIRECT_SYSTEM else BridgeBackend.UNAVAILABLE
    }

    fun writeSystemInt(key: String, value: Int): Boolean {
        if (ensureBound(900L)) {
            if (runCatching { bridgeRef.get()?.writeSystemInt(key, value) == true }.getOrDefault(false)) return true
        }
        return try {
            Settings.System.putInt(context.contentResolver, key, value) &&
                Settings.System.getInt(context.contentResolver, key, Int.MIN_VALUE) == value
        } catch (_: Throwable) { false }
    }

    fun readSystemInt(key: String, defaultValue: Int): Int {
        if (ensureBound(300L)) {
            runCatching { return bridgeRef.get()?.readSystemInt(key, defaultValue) ?: defaultValue }
        }
        return try { Settings.System.getInt(context.contentResolver, key, defaultValue) } catch (_: Throwable) { defaultValue }
    }

    fun readGlobalInt(key: String, defaultValue: Int): Int =
        try { Settings.Global.getInt(context.contentResolver, key, defaultValue) } catch (_: Throwable) { defaultValue }
}
