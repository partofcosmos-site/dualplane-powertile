package com.dualplane.powertile

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class CachedNotif(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val contentIntent: PendingIntent?,
    val autoCancel: Boolean,
    val postTimeMs: Long
)

object NotifPopupEngine {
    private const val TAG = "NotifPopupEngine"
    private const val WINDOWING_MODE_FULLSCREEN = 1
    private const val WINDOWING_MODE_FREEFORM = 5

    private val io = Executors.newSingleThreadExecutor()
    private val cache = ConcurrentHashMap<String, CachedNotif>()
    private val recentHandled = ConcurrentHashMap<String, Long>()

    fun cacheNotification(context: Context, sbn: StatusBarNotification): CachedNotif {
        val extras = sbn.notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (extras?.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras?.getCharSequence(Notification.EXTRA_SUB_TEXT))
            ?.toString()?.trim().orEmpty()
        val appLabel = resolveAppLabel(context, sbn.packageName)
        val autoCancel = (sbn.notification.flags and Notification.FLAG_AUTO_CANCEL) != 0
        val item = CachedNotif(
            key = sbn.key,
            packageName = sbn.packageName,
            appLabel = appLabel,
            title = title.ifBlank { appLabel },
            text = text,
            contentIntent = sbn.notification.contentIntent,
            autoCancel = autoCancel,
            postTimeMs = SystemClock.elapsedRealtime()
        )
        cache[sbn.key] = item
        pruneCache()
        return item
    }

    fun getCached(key: String): CachedNotif? = cache[key]

    fun markHandled(key: String) {
        recentHandled[key] = SystemClock.elapsedRealtime()
    }

    fun wasHandledRecently(key: String, windowMs: Long = 4500L): Boolean {
        val ts = recentHandled[key] ?: return false
        return (SystemClock.elapsedRealtime() - ts) < windowMs
    }

    private fun pruneCache() {
        if (cache.size <= 48) return
        val oldest = cache.entries.sortedBy { it.value.postTimeMs }.take(cache.size - 32)
        for (e in oldest) cache.remove(e.key)
    }

    fun resolveAppLabel(context: Context, pkg: String): String {
        return try {
            val pm = context.packageManager
            val ai = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(ai).toString()
        } catch (_: Throwable) {
            pkg.substringAfterLast('.')
        }
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
        val expected = ComponentName(context, NotifPopupListenerService::class.java).flattenToString()
        val shortExpected = ComponentName(context, NotifPopupListenerService::class.java).flattenToShortString()
        return flat.split(':').any { it == expected || it == shortExpected }
    }

    fun isOverlayPermissionGranted(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun queryForegroundPackage(context: Context): String? {
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 60_000L, now)
            stats?.maxByOrNull { it.lastTimeUsed }?.packageName
        } catch (_: Throwable) {
            null
        }
    }

    fun computeCenteredPopupBounds(context: Context): Rect {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val displayRect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
        val dw = displayRect.width().coerceAtLeast(800)
        val dh = displayRect.height().coerceAtLeast(800)
        val wf = NotifPopupPrefs.getWidthFraction(context)
        val hf = NotifPopupPrefs.getHeightFraction(context)
        val w = (dw * wf).toInt().coerceIn(520, dw - 96)
        val h = (dh * hf).toInt().coerceIn(600, dh - 140)
        val left = (dw - w) / 2
        val top = ((dh - h) / 2).coerceAtLeast(84)
        return Rect(left, top, left + w, top + h)
    }

    fun buildCleanBackgroundOptions(): ActivityOptions {
        val opts = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                opts.setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
            }
        }
        return opts
    }

    fun buildWindowingOptions(windowingMode: Int, bounds: Rect?): ActivityOptions {
        val opts = buildCleanBackgroundOptions()
        if (bounds != null) {
            opts.launchBounds = bounds
        }
        runCatching {
            val m = ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
            m.invoke(opts, windowingMode)
        }
        return opts
    }

    fun launchNotificationInPopup(context: Context, item: CachedNotif, fromBanner: Boolean): Boolean {
        markHandled(item.key)
        val appCtx = context.applicationContext
        val bounds = computeCenteredPopupBounds(appCtx)

        if (fromBanner && item.autoCancel) {
            NotifPopupListenerService.cancelByKey(item.key)
        }

        io.execute {
            var temporarilySwitchedDisplay = false
            try {
                WorkspaceDeskEngine.enforceUniversalFlags(appCtx)
                val hasShizuku = ShizukuShell.hasPermission()
                val alreadyFreeformDisplay = if (hasShizuku) WorkspaceDeskEngine.isDisplayFreeform() else false

                // Android 17 / One UI 9 drops PendingIntent.send() when freeform launchBounds
                // are forced on a fullscreen display from a non-system overlay. Flip display
                // windowing mode to freeform (5) around the clean PendingIntent send, then restore.
                if (hasShizuku && !alreadyFreeformDisplay) {
                    val (rc, _) = ShizukuShell.exec("cmd window set-display-windowing-mode -d 0 5", 2000L)
                    if (rc == 0) temporarilySwitchedDisplay = true
                }

                val opts = if (hasShizuku) {
                    buildCleanBackgroundOptions()
                } else {
                    buildWindowingOptions(WINDOWING_MODE_FREEFORM, bounds)
                }

                var sentViaPendingIntent = false
                val pi = item.contentIntent
                if (pi != null) {
                    sentViaPendingIntent = runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            pi.send(opts.toBundle())
                        } else {
                            pi.send(appCtx, 0, null, null, null, null, opts.toBundle())
                        }
                        true
                    }.onFailure {
                        Log.w(TAG, "PendingIntent send failed for ${item.packageName}: ${it.message}")
                    }.getOrDefault(false)
                }

                if (!sentViaPendingIntent) {
                    val launchIntent = appCtx.packageManager.getLaunchIntentForPackage(item.packageName)
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching {
                            appCtx.startActivity(launchIntent, opts.toBundle())
                            sentViaPendingIntent = true
                        }.onFailure {
                            Log.w(TAG, "Fallback startActivity failed: ${it.message}")
                        }
                    }
                }

                Thread.sleep(360L)
                enforceTaskFreeformViaShizuku(item.packageName, bounds, forceRelaunch = !sentViaPendingIntent)
                NotifPopupPrefs.recordEvent(appCtx, "Pop-Up: ${item.appLabel} (${bounds.width()}x${bounds.height()})", isPopup = true)
            } catch (t: Throwable) {
                Log.w(TAG, "launchNotificationInPopup failed: ${t.message}")
            } finally {
                if (temporarilySwitchedDisplay) {
                    runCatching { Thread.sleep(180L) }
                    ShizukuShell.exec("cmd window set-display-windowing-mode -d 0 1", 2000L)
                }
            }
        }
        return true
    }

    fun launchNotificationInFullscreen(context: Context, item: CachedNotif, fromBanner: Boolean): Boolean {
        markHandled(item.key)
        val appCtx = context.applicationContext
        val opts = buildCleanBackgroundOptions()

        var ok = false
        val pi = item.contentIntent
        if (pi != null) {
            ok = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    pi.send(opts.toBundle())
                } else {
                    pi.send(appCtx, 0, null, null, null, null, opts.toBundle())
                }
                true
            }.getOrDefault(false)
        }

        if (!ok) {
            val launchIntent = appCtx.packageManager.getLaunchIntentForPackage(item.packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ok = runCatching {
                    appCtx.startActivity(launchIntent, opts.toBundle())
                    true
                }.getOrDefault(false)
            }
        }

        if (fromBanner && item.autoCancel) {
            NotifPopupListenerService.cancelByKey(item.key)
        }

        io.execute {
            if (ShizukuShell.hasPermission()) {
                runCatching { Thread.sleep(220L) }
                expandPackageToFullscreenViaShizuku(item.packageName)
            }
        }

        NotifPopupPrefs.recordEvent(appCtx, "Full Screen: ${item.appLabel}", isPopup = false)
        return ok
    }

    fun interceptShadeClickToPopup(context: Context, item: CachedNotif) {
        markHandled(item.key)
        val appCtx = context.applicationContext
        WorkspaceDeskEngine.enforceUniversalFlags(appCtx)
        val bounds = computeCenteredPopupBounds(appCtx)
        io.execute {
            try {
                Thread.sleep(220L)
                val converted = enforceTaskFreeformViaShizuku(item.packageName, bounds, forceRelaunch = true)
                if (!converted) {
                    val opts = buildWindowingOptions(WINDOWING_MODE_FREEFORM, bounds)
                    val launchIntent = appCtx.packageManager.getLaunchIntentForPackage(item.packageName)
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { appCtx.startActivity(launchIntent, opts.toBundle()) }
                    }
                }
                NotifPopupPrefs.recordEvent(appCtx, "Shade->Pop-Up: ${item.appLabel}", isPopup = true)
            } catch (t: Throwable) {
                Log.w(TAG, "Shade intercept failed: ${t.message}")
            }
        }
    }

    fun expandPackageToFullscreenViaShizuku(pkg: String): Boolean {
        if (!ShizukuShell.hasPermission()) return false
        val comp = findTopComponentForPackage(pkg) ?: return false
        val (code, _) = ShizukuShell.exec("am start --windowingMode 1 -n $comp", 3000L)
        return code == 0
    }

    private fun enforceTaskFreeformViaShizuku(pkg: String, bounds: Rect, forceRelaunch: Boolean): Boolean {
        if (!ShizukuShell.hasPermission()) return false
        val (_, dump) = ShizukuShell.exec(
            "dumpsys activity activities | grep -E 'Task\\{|topActivity=|realActivity=|mWindowingMode' | grep -B1 -A2 '$pkg' | head -n 16",
            3000L
        )
        val hasVisibleTask = dump.contains("visible=true", ignoreCase = true)
        val alreadyFreeform = dump.contains("freeform", ignoreCase = true) || dump.contains("mode=5")
        val taskId = Regex("""#(\d+)""").find(dump)?.groupValues?.get(1)?.toIntOrNull()
        val comp = extractComponent(dump, pkg) ?: findLaunchComponent(pkg)

        if (alreadyFreeform && hasVisibleTask) {
            if (taskId != null) {
                ShizukuShell.exec(
                    "cmd activity task resize $taskId ${bounds.left} ${bounds.top} ${bounds.right} ${bounds.bottom}",
                    2500L
                )
            }
            return true
        }

        if ((forceRelaunch || !alreadyFreeform || !hasVisibleTask) && comp != null) {
            val (code, _) = ShizukuShell.exec("am start --windowingMode 5 -n $comp", 3000L)
            if (taskId != null) {
                ShizukuShell.exec(
                    "cmd activity task resize $taskId ${bounds.left} ${bounds.top} ${bounds.right} ${bounds.bottom}",
                    2500L
                )
            }
            return code == 0
        }
        return false
    }

    private fun findTopComponentForPackage(pkg: String): String? {
        val (_, dump) = ShizukuShell.exec(
            "dumpsys activity activities | grep -E 'topActivity=|realActivity=' | grep '$pkg' | head -n 3",
            2500L
        )
        return extractComponent(dump, pkg) ?: findLaunchComponent(pkg)
    }

    private fun extractComponent(raw: String, pkg: String): String? {
        val escaped = Regex.escape(pkg)
        val match = Regex("""($escaped/[a-zA-Z0-9._$]+)""").find(raw)
        return match?.groupValues?.get(1)
    }

    private fun findLaunchComponent(pkg: String): String? {
        val (_, raw) = ShizukuShell.exec("cmd package resolve-activity --brief $pkg | tail -n 1", 2500L)
        val trimmed = raw.trim()
        return if (trimmed.contains("/") && trimmed.startsWith(pkg)) trimmed else null
    }
}
