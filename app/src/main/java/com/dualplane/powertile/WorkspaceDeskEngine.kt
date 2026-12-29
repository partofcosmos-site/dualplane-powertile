package com.dualplane.powertile

import android.content.Context
import android.provider.Settings

data class DeskSnapshot(
    val activeDeskId: Int?,
    val deskIds: List<Int>
)

object WorkspaceDeskEngine {
    private const val WMSHELL_PREFIX =
        "dumpsys activity service com.android.systemui/.SystemUIService WMShell"
    private const val PREF_DESK = "powertile_popup_mode"
    private const val KEY_PREV_TASKBAR_STYLE = "prev_taskbar_style_type"

    fun isDisplayFreeform(): Boolean {
        if (!ShizukuShell.hasPermission()) return false
        val (_, out) = ShizukuShell.exec("cmd window get-display-windowing-mode -d 0", 2000L)
        return out.contains("freeform", ignoreCase = true)
    }

    fun setGlobalPopupMode(context: Context, enabled: Boolean): Pair<Boolean, String> {
        enforceUniversalFlags(context)
        if (!ShizukuShell.isBinderAlive()) return false to "Start Shizuku"
        if (!ShizukuShell.hasPermission()) {
            ShizukuShell.requestPermission()
            return false to "Grant Shizuku"
        }
        val sp = context.applicationContext.getSharedPreferences(PREF_DESK, Context.MODE_PRIVATE)
        val modeId = if (enabled) 5 else 1
        val (code, _) = ShizukuShell.exec("cmd window set-display-windowing-mode -d 0 $modeId", 2500L)
        if (code != 0) return false to "Mode Error"

        if (enabled) {
            val prevStyle = runCatching {
                Settings.Global.getInt(context.contentResolver, "taskbar_style_type", 1)
            }.getOrDefault(1)
            if (prevStyle != 0) {
                sp.edit().putInt(KEY_PREV_TASKBAR_STYLE, prevStyle).apply()
            }
            ShizukuShell.exec("settings put global task_bar 1; settings put global taskbar_style_type 0", 2000L)
            return true to "Taskbar Pop-Up"
        } else {
            val restoreStyle = sp.getInt(KEY_PREV_TASKBAR_STYLE, 1)
            ShizukuShell.exec("settings put global taskbar_style_type $restoreStyle", 2000L)
            return true to "Fullscreen"
        }
    }

    fun enforceUniversalFlags(context: Context): Boolean {
        val cr = context.contentResolver
        var ok = true
        val intFlags = mapOf(
            "enable_freeform_support" to 1,
            "enable_non_resizable_multi_window" to 1,
            "force_resizable_activities" to 1,
            "force_desktop_mode_on_external_displays" to 1,
            "notification_freeform_menuitem" to 1
        )
        for ((k, v) in intFlags) {
            runCatching { Settings.Global.putInt(cr, k, v) }.onFailure { ok = false }
        }
        runCatching {
            Settings.Global.putString(cr, "settings_enable_monitor_phantom_procs", "false")
        }.onFailure { ok = false }

        if (ShizukuShell.hasPermission()) {
            ShizukuShell.exec(
                "device_config set_sync_disabled_for_tests persistent; " +
                    "device_config put activity_manager max_phantom_processes 2147483647",
                2500L
            )
        }
        return ok
    }

    fun queryDesks(): DeskSnapshot {
        val (_, raw) = ShizukuShell.exec(
            "$WMSHELL_PREFIX | grep -E 'Desk ID= [0-9]+, Desk Display ID=0|activeDesk='",
            3500L
        )
        var activeDesk: Int? = null
        val deskSet = linkedSetOf<Int>()
        val activeRegex = Regex("""activeDesk=(\d+)""")
        val deskRegex = Regex("""Desk ID=\s*(\d+),\s*Desk Display ID=0""")
        for (line in raw.lines()) {
            activeRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let {
                activeDesk = it
            }
            deskRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let {
                deskSet.add(it)
            }
        }
        return DeskSnapshot(activeDesk, deskSet.sorted())
    }

    fun cycleNextDesk(context: Context): Pair<Boolean, String> {
        enforceUniversalFlags(context)
        if (!ShizukuShell.isBinderAlive()) return false to "Start Shizuku"
        if (!ShizukuShell.hasPermission()) {
            ShizukuShell.requestPermission()
            return false to "Grant Shizuku"
        }

        var snap = queryDesks()
        if (snap.deskIds.size < 2) {
            ShizukuShell.exec("$WMSHELL_PREFIX desktopmode createDesk 0", 3000L)
            snap = queryDesks()
        }
        if (snap.deskIds.isEmpty()) {
            return false to "No Desk (Open DeX)"
        }
        val curIdx = snap.activeDeskId?.let { snap.deskIds.indexOf(it) } ?: -1
        val nextIdx = (curIdx + 1) % snap.deskIds.size
        val nextId = snap.deskIds[nextIdx]
        ShizukuShell.exec("$WMSHELL_PREFIX desktopmode activateDesk $nextId 0", 3000L)
        return true to "Desk ${nextIdx + 1}/${snap.deskIds.size}"
    }

    fun popOrOverflowFocused(context: Context): Pair<Boolean, String> {
        enforceUniversalFlags(context)
        if (!ShizukuShell.isBinderAlive()) return false to "Start Shizuku"
        if (!ShizukuShell.hasPermission()) {
            ShizukuShell.requestPermission()
            return false to "Grant Shizuku"
        }

        var snap = queryDesks()
        if (snap.activeDeskId != null) {
            if (snap.deskIds.size < 2) {
                ShizukuShell.exec("$WMSHELL_PREFIX desktopmode createDesk 0", 3000L)
                snap = queryDesks()
            }
            if (snap.deskIds.size >= 2) {
                val curIdx = snap.deskIds.indexOf(snap.activeDeskId)
                val nextIdx = (if (curIdx >= 0) curIdx + 1 else 0) % snap.deskIds.size
                val targetDesk = snap.deskIds[nextIdx]
                ShizukuShell.exec("$WMSHELL_PREFIX desktopmode moveTaskToDesk 0 $targetDesk", 3000L)
                return true to "Moved -> D${nextIdx + 1}"
            }
        }

        val (_, topRaw) = ShizukuShell.exec(
            "dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | head -n 3",
            3000L
        )
        val compRegex = Regex("""([a-zA-Z0-9._]+/[a-zA-Z0-9._$]+)""")
        val comp = compRegex.findAll(topRaw)
            .map { it.groupValues[1] }
            .firstOrNull { !it.contains("launcher") && !it.contains("systemui") && !it.contains("powertile") }
            ?: return false to "Open an app first"

        ShizukuShell.exec("am start --windowingMode 5 -n $comp", 3000L)
        return true to "Popped Freeform"
    }

    fun summarySubtitle(): String {
        if (!ShizukuShell.isBinderAlive()) return "Shizuku Off"
        if (!ShizukuShell.hasPermission()) return "Tap to Grant"
        val snap = queryDesks()
        if (snap.activeDeskId != null && snap.deskIds.isNotEmpty()) {
            val idx = snap.deskIds.indexOf(snap.activeDeskId).coerceAtLeast(0)
            return "Desk ${idx + 1}/${snap.deskIds.size}"
        }
        return if (snap.deskIds.isNotEmpty()) "${snap.deskIds.size} Desks Ready" else "8-Win Ready"
    }
}
