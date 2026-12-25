package com.dualplane.powertile

import android.app.Application

class PowerTileApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Warm up the persistent targetSdk=22 PowerBridge AIDL connection immediately
        PowerEngine.bridge(this).connectAsync()
    }
}
