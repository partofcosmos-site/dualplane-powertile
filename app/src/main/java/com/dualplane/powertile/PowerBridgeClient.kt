package com.dualplane.powertile

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import com.dualplane.powertile.bridge.IPowerBridge
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

enum class BridgeBackend(val label: String) {
    HELPER_AIDL("HELPER v600"),
    DIRECT_SYSTEM("DIRECT SYS"),
    UNAVAILABLE("NO BRIDGE")
}

class PowerBridgeClient(context: Context) {

    private val appContext = context.applicationContext
    private val bridgeRef = AtomicReference<IPowerBridge?>(null)
    private val bindAttempted = AtomicBoolean(false)
    private val latchRef = AtomicReference(CountDownLatch(1))

    private val persistentConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            bridgeRef.set(IPowerBridge.Stub.asInterface(service))
            latchRef.get().countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bridgeRef.set(null)
            bindAttempted.set(false)
            latchRef.set(CountDownLatch(1))
        }

        override fun onBindingDied(name: ComponentName?) {
            bridgeRef.set(null)
            bindAttempted.set(false)
            latchRef.set(CountDownLatch(1))
        }

        override fun onNullBinding(name: ComponentName?) {
            bridgeRef.set(null)
            bindAttempted.set(false)
            latchRef.get().countDown()
        }
    }

    fun hasWriteSecureSettings(): Boolean =
        appContext.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun isHelperInstalled(): Boolean = try {
        appContext.packageManager.getPackageInfo("com.dualplane.powertile.helper", 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun isAlive(): Boolean = bridgeRef.get()?.asBinder()?.isBinderAlive == true

    /**
     * Non-blocking bind trigger. Safe to call on Main thread or any background thread.
     */
    fun connectAsync(): Boolean {
        if (isAlive()) return true
        if (!isHelperInstalled()) return false
        if (bindAttempted.compareAndSet(false, true)) {
            latchRef.set(CountDownLatch(1))
            val intent = Intent("com.dualplane.powertile.action.BIND_BRIDGE").apply {
                setPackage("com.dualplane.powertile.helper")
            }
            val bound = runCatching {
                appContext.bindService(intent, persistentConn, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
            if (!bound) {
                bindAttempted.set(false)
                latchRef.get().countDown()
                return false
            }
        }
        return true
    }

    /**
     * Ensures AIDL bridge is bound. NEVER blocks the Main Looper (which would deadlock
     * ServiceConnection.onServiceConnected). On background threads, waits up to timeoutMs.
     */
    fun ensureBound(timeoutMs: Long = 1200L): Boolean {
        if (isAlive()) return true
        if (!connectAsync()) return false
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // Never block Main Looper waiting for onServiceConnected (which runs on Main Looper)
            return isAlive()
        }
        runCatching { latchRef.get().await(timeoutMs, TimeUnit.MILLISECONDS) }
        return isAlive()
    }

    fun activeBackend(): BridgeBackend {
        if (ensureBound(600L)) {
            if (runCatching { (bridgeRef.get()?.ping() ?: 0) >= 600 }.getOrDefault(false)) {
                return BridgeBackend.HELPER_AIDL
            }
        }
        return if (Settings.System.canWrite(appContext)) {
            BridgeBackend.DIRECT_SYSTEM
        } else {
            BridgeBackend.UNAVAILABLE
        }
    }

    fun writeSystemInt(key: String, value: Int): Boolean {
        if (ensureBound(1200L)) {
            if (runCatching { bridgeRef.get()?.writeSystemInt(key, value) == true }.getOrDefault(false)) {
                return true
            }
        }
        return try {
            Settings.System.putInt(appContext.contentResolver, key, value) &&
                Settings.System.getInt(appContext.contentResolver, key, Int.MIN_VALUE) == value
        } catch (_: Throwable) {
            false
        }
    }

    fun readSystemInt(key: String, defaultValue: Int): Int {
        if (ensureBound(400L)) {
            runCatching { return bridgeRef.get()?.readSystemInt(key, defaultValue) ?: defaultValue }
        }
        return try {
            Settings.System.getInt(appContext.contentResolver, key, defaultValue)
        } catch (_: Throwable) {
            defaultValue
        }
    }

    fun writeGlobalInt(key: String, value: Int): Boolean {
        if (ensureBound(1000L)) {
            if (runCatching { bridgeRef.get()?.writeGlobalInt(key, value) == true }.getOrDefault(false)) {
                return true
            }
        }
        return try {
            Settings.Global.putInt(appContext.contentResolver, key, value) &&
                Settings.Global.getInt(appContext.contentResolver, key, Int.MIN_VALUE) == value
        } catch (_: Throwable) {
            false
        }
    }

    fun readGlobalInt(key: String, defaultValue: Int): Int =
        try {
            Settings.Global.getInt(appContext.contentResolver, key, defaultValue)
        } catch (_: Throwable) {
            defaultValue
        }
}
