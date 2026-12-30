package com.dualplane.powertile

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.lang.ref.WeakReference

class NotifPopupListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanceRef = WeakReference(this)
        isBound = true
        PowerKeeperService.ensureRunningForNotifPopup(this)
        Log.i(TAG, "NotifPopupListenerService connected")
    }

    override fun onListenerDisconnected() {
        isBound = false
        instanceRef = null
        if (NotifPopupPrefs.getMode(this) != NotifOpenMode.OFF) {
            runCatching {
                requestRebind(ComponentName(this, NotifPopupListenerService::class.java))
            }
        }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val mode = NotifPopupPrefs.getMode(this)
        if (mode == NotifOpenMode.OFF) return
        if (NotifPopupPrefs.isExcluded(this, sbn.packageName)) return
        if (sbn.isOngoing) return
        val flags = sbn.notification.flags
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (sbn.notification.contentIntent == null) return

        val cached = NotifPopupEngine.cacheNotification(this, sbn)

        if (!NotifPopupPrefs.isSmartBannerEnabled(this)) return
        if (!NotifPopupEngine.isOverlayPermissionGranted(this)) return

        val fgPkg = NotifPopupEngine.queryForegroundPackage(this)
        if (fgPkg != null && fgPkg == sbn.packageName) return

        when (mode) {
            NotifOpenMode.POPUP_DEFAULT -> NotifPopupOverlayHud.showIncomingBanner(this, cached)
            NotifOpenMode.ASK_HUD -> NotifPopupOverlayHud.showChooserHud(this, cached)
            NotifOpenMode.OFF -> Unit
        }
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        if (sbn == null) return
        if (reason != REASON_CLICK) return
        val mode = NotifPopupPrefs.getMode(this)
        if (mode == NotifOpenMode.OFF) return
        if (!NotifPopupPrefs.isInterceptShadeEnabled(this)) return
        if (NotifPopupPrefs.isExcluded(this, sbn.packageName)) return
        if (NotifPopupEngine.wasHandledRecently(sbn.key)) return

        val item = NotifPopupEngine.getCached(sbn.key) ?: NotifPopupEngine.cacheNotification(this, sbn)
        when (mode) {
            NotifOpenMode.POPUP_DEFAULT -> {
                NotifPopupEngine.interceptShadeClickToPopup(this, item)
                NotifPopupOverlayHud.showOpenedInPopupPill(this, item)
            }
            NotifOpenMode.ASK_HUD -> {
                NotifPopupOverlayHud.showChooserHud(this, item)
            }
            NotifOpenMode.OFF -> Unit
        }
    }

    companion object {
        private const val TAG = "NotifPopupListener"
        @Volatile
        var isBound: Boolean = false
            private set

        @Volatile
        private var instanceRef: WeakReference<NotifPopupListenerService>? = null

        fun cancelByKey(key: String) {
            runCatching { instanceRef?.get()?.cancelNotification(key) }
        }
    }
}
