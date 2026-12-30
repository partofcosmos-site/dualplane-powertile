package com.dualplane.powertile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.concurrent.Executors

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val pending = goAsync()
            Executors.newSingleThreadExecutor().execute {
                try {
                    PowerEngine.applyMode(context, PowerMode.FAST_45W, "boot")
                    WorkspaceDeskEngine.enforceUniversalFlags(context)
                    PowerKeeperService.ensureRunningForNotifPopup(context)
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
