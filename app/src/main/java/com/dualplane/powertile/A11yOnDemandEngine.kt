package com.dualplane.powertile

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.PowerManager
import android.provider.Settings

data class ManagedA11yService(
    val key: String,
    val label: String,
    val subtitle: String,
    val component: String,
    val triggerPackage: String,
    val autoArmDefault: Boolean = true
)

object A11yOnDemandEngine {
    private const val PREFS = "powertile_a11y_ondemand"
    private const val KEY_AUTO_ARM = "auto_arm_enabled"
    private const val KEY_PINNED_PREFIX = "pinned_"
    private const val KEY_AUTO_ARMED_PREFIX = "auto_armed_ts_"
    private const val DISARM_DELAY_MS = 30_000L

    // Core always-on services preserved during Lean DeX mode
    val CORE_COMPONENTS = listOf(
        "dev.silver.burble/dev.silver.burble.InsertionService",
        "com.dualplane.inkglass/com.dualplane.inkglass.overlay.InkAccessibilityService",
        "com.dualplane.gemini/com.dualplane.gemini.RobinHudAccessibilityService"
    )

    // Redundant / heavy bloat stripped in Lean DeX mode
    val BLOAT_COMPONENTS = setOf(
        "com.omkar.voiceflow/com.omkar.voiceflow.VoiceFlowAccessibilityService",
        "com.x8bit.bitwarden/com.x8bit.bitwarden.Accessibility.AccessibilityService",
        "dev.oneui.honeyboard.ctrloverlay/dev.oneui.honeyboard.ctrloverlay.HoneyBoardCtrlOverlayService",
        "app.whisperian.client/app.whisperian.client.core.WhisperianAccessibilityService",
        "neth.iecal.curbox/neth.iecal.curbox.services.AppBlockerService"
    )

    val MANAGED_SERVICES = listOf(
        ManagedA11yService(
            key = "closepaw",
            label = "ClosePaw Agent",
            subtitle = "Auto-arms when ClosePaw opens · disarms 30s after exit",
            component = "ai.closepaw/ai.closepaw.app.AgentService",
            triggerPackage = "ai.closepaw",
            autoArmDefault = true
        ),
        ManagedA11yService(
            key = "opencyvis",
            label = "OpenCyvis Virtual Display",
            subtitle = "Auto-arms when OpenCyvis opens · disarms 30s after exit",
            component = "ai.opencyvis.standard/ai.opencyvis.accessibility.VdAccessibilityService",
            triggerPackage = "ai.opencyvis.standard",
            autoArmDefault = true
        ),
        ManagedA11yService(
            key = "noir",
            label = "Artemis / Noir Keyboard",
            subtitle = "Auto-arms during PC streaming · avoids DeX keystroke lag",
            component = "com.limelight.noir/com.limelight.KeyboardAccessibilityService",
            triggerPackage = "com.limelight.noir",
            autoArmDefault = true
        ),
        ManagedA11yService(
            key = "nabla",
            label = "Nabla TypeMath",
            subtitle = "Auto-arms when TypeMath opens · avoids BT keyboard lag",
            component = "com.ph.nabla_typemath/com.ph.nabla_typemath.MathTypeService",
            triggerPackage = "com.ph.nabla_typemath",
            autoArmDefault = true
        ),
        ManagedA11yService(
            key = "spenpro",
            label = "SPenPro Gestures",
            subtitle = "Manual toggle · keep OFF in DeX to prevent S Pen conflict",
            component = "xyz.inspoapps.spenpro/xyz.inspoapps.spenpro.service.GestureService",
            triggerPackage = "xyz.inspoapps.spenpro",
            autoArmDefault = false
        ),
        ManagedA11yService(
            key = "whisperian_autocopy",
            label = "Whisperian AutoCopy Bridge",
            subtitle = "Optional cloud clipboard sync to Voice Twin",
            component = "dev.dualplane.whisperian.autocopy/dev.dualplane.whisperian.autocopy.WhisperianAutoCopyService",
            triggerPackage = "dev.dualplane.whisperian.autocopy",
            autoArmDefault = false
        )
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isAutoArmEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_AUTO_ARM, true)

    fun setAutoArmEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_ARM, enabled).apply()
    }

    fun getEnabledServices(ctx: Context): LinkedHashSet<String> {
        val raw = runCatching {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        val set = LinkedHashSet<String>()
        raw.split(':').map { it.trim() }.filter { it.isNotEmpty() }.forEach { set.add(it) }
        return set
    }

    fun writeEnabledServices(ctx: Context, services: Collection<String>): Boolean {
        val joined = services.distinct().joinToString(":")
        return runCatching {
            val ok = Settings.Secure.putString(
                ctx.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                joined
            )
            Settings.Secure.putInt(
                ctx.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                if (services.isNotEmpty()) 1 else 0
            )
            ok
        }.getOrDefault(false)
    }

    fun isServiceEnabled(ctx: Context, component: String): Boolean {
        return getEnabledServices(ctx).contains(component)
    }

    fun getActiveCount(ctx: Context): Int = getEnabledServices(ctx).size

    fun isLeanModeActive(ctx: Context): Boolean {
        val current = getEnabledServices(ctx)
        val hasBloat = current.any { it in BLOAT_COMPONENTS }
        return !hasBloat && current.size <= CORE_COMPONENTS.size + 1
    }

    fun setServiceEnabled(ctx: Context, component: String, enabled: Boolean, pinManual: Boolean = false, key: String? = null): Boolean {
        val current = getEnabledServices(ctx)
        val changed = if (enabled) current.add(component) else current.remove(component)
        if (pinManual && key != null) {
            prefs(ctx).edit().putBoolean(KEY_PINNED_PREFIX + key, enabled).apply()
        }
        return if (changed) writeEnabledServices(ctx, current) else true
    }

    fun applyLeanDexNow(ctx: Context): Boolean {
        val p = prefs(ctx).edit()
        MANAGED_SERVICES.forEach { svc ->
            p.putBoolean(KEY_PINNED_PREFIX + svc.key, false)
            p.remove(KEY_AUTO_ARMED_PREFIX + svc.key)
        }
        p.apply()
        val ok = writeEnabledServices(ctx, CORE_COMPONENTS)
        if (ok) {
            PowerEngine.log(ctx, "A11Y LEAN DEX applied (${CORE_COMPONENTS.size} core services)")
        }
        return ok
    }

    fun tickAutoArm(ctx: Context) {
        if (!isAutoArmEnabled(ctx)) return
        val pm = ctx.getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isInteractive) return

        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val events = runCatching { usm.queryEvents(now - 10_000L, now) }.getOrNull() ?: return
        val evt = UsageEvents.Event()
        var latestPkg: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(evt)
            if (evt.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                latestPkg = evt.packageName
            }
        }

        val sp = prefs(ctx)
        val current = getEnabledServices(ctx)
        var dirty = false

        for (svc in MANAGED_SERVICES) {
            if (!svc.autoArmDefault) continue
            val pinned = sp.getBoolean(KEY_PINNED_PREFIX + svc.key, false)
            if (pinned) continue

            if (latestPkg == svc.triggerPackage) {
                if (!current.contains(svc.component)) {
                    current.add(svc.component)
                    dirty = true
                    PowerEngine.log(ctx, "A11Y AUTO-ARM: ${svc.label}")
                }
                sp.edit().putLong(KEY_AUTO_ARMED_PREFIX + svc.key, now).apply()
            } else {
                val armedAt = sp.getLong(KEY_AUTO_ARMED_PREFIX + svc.key, 0L)
                if (armedAt > 0L && now - armedAt >= DISARM_DELAY_MS) {
                    if (current.remove(svc.component)) {
                        dirty = true
                        PowerEngine.log(ctx, "A11Y AUTO-DISARM: ${svc.label}")
                    }
                    sp.edit().remove(KEY_AUTO_ARMED_PREFIX + svc.key).apply()
                }
            }
        }

        if (dirty) {
            writeEnabledServices(ctx, current)
        }
    }
}
