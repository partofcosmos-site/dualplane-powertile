package com.dualplane.powertile

import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dualplane.powertile.ui.ObsidianTokens
import com.dualplane.powertile.ui.PowerOscilloscope
import com.dualplane.powertile.ui.PowerRingSnapshot
import com.dualplane.powertile.ui.PowerTileTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF07080B.toInt()),
            navigationBarStyle = SystemBarStyle.dark(0xFF07080B.toInt())
        )
        setContent {
            PowerTileTheme {
                PowerConsoleScreen(
                    onPinPowerTile = { requestPinTile(PowerModeTileService::class.java, "Power Mode", R.drawable.ic_qs_bypass) },
                    onPinUsbTile = { requestPinTile(UsbReverseTileService::class.java, "USB Reverse", R.drawable.ic_qs_usb_reverse) },
                    onPinNotifTile = { requestPinTile(NotifPopupTileService::class.java, "Notif Pop-Up", R.drawable.ic_qs_bypass) },
                    onOpenUsbRole = { openUsbRoleSettings() },
                    onOpenBatteryProtect = { openBatteryProtectSettings() }
                )
            }
        }
    }

    private fun requestPinTile(cls: Class<*>, label: String, iconRes: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getSystemService(StatusBarManager::class.java)?.requestAddTileService(
                ComponentName(this, cls),
                label,
                Icon.createWithResource(this, iconRes),
                mainExecutor
            ) { }
        }
    }

    private fun openUsbRoleSettings() {
        val candidates = listOf(
            Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.Settings\$UsbDetailsActivity")),
            Intent("android.settings.USB_SETTINGS"),
            Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
        )
        for (i in candidates) {
            if (runCatching { startActivity(i); true }.getOrDefault(false)) return
        }
    }

    private fun openBatteryProtectSettings() {
        val candidates = listOf(
            Intent().setComponent(ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")),
            Intent(Intent.ACTION_POWER_USAGE_SUMMARY),
            Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
        )
        for (i in candidates) {
            if (runCatching { startActivity(i); true }.getOrDefault(false)) return
        }
    }
}

@Composable
private fun PowerConsoleScreen(
    onPinPowerTile: () -> Unit,
    onPinUsbTile: () -> Unit,
    onPinNotifTile: () -> Unit,
    onOpenUsbRole: () -> Unit,
    onOpenBatteryProtect: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()

    var state by remember { mutableStateOf(PowerState()) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }
    var feedbackIsError by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }

    val capacity = 120
    val wattsBuf = remember { FloatArray(capacity) }
    val voltsBuf = remember { FloatArray(capacity) }
    val maBuf = remember { FloatArray(capacity) }
    val tempBuf = remember { FloatArray(capacity) }
    var sampleCount by remember { mutableIntStateOf(0) }
    var tickVersion by remember { mutableLongStateOf(0L) }

    fun refreshAsync() {
        scope.launch {
            val (s, log) = withContext(Dispatchers.IO) {
                PowerEngine.sample(context, autoHealUnplugged = false) to PowerEngine.getLog(context)
            }
            state = s
            logText = log
        }
    }

    LaunchedEffect(Unit) {
        PowerEngine.bridge(context).connectAsync()
        while (true) {
            val (s, log) = withContext(Dispatchers.IO) {
                PowerEngine.sample(context, autoHealUnplugged = false) to PowerEngine.getLog(context)
            }
            state = s
            logText = log
            if (sampleCount < capacity) {
                wattsBuf[sampleCount] = s.watts
                voltsBuf[sampleCount] = s.voltageV
                maBuf[sampleCount] = s.currentMa
                tempBuf[sampleCount] = s.tempC
                sampleCount++
            } else {
                System.arraycopy(wattsBuf, 1, wattsBuf, 0, capacity - 1)
                System.arraycopy(voltsBuf, 1, voltsBuf, 0, capacity - 1)
                System.arraycopy(maBuf, 1, maBuf, 0, capacity - 1)
                System.arraycopy(tempBuf, 1, tempBuf, 0, capacity - 1)
                wattsBuf[capacity - 1] = s.watts
                voltsBuf[capacity - 1] = s.voltageV
                maBuf[capacity - 1] = s.currentMa
                tempBuf[capacity - 1] = s.tempC
            }
            tickVersion++
            delay(1000L)
        }
    }

    val accent = when {
        state.mode == PowerMode.BYPASS_PPS && state.pmicBypassConfirmed -> ObsidianTokens.PhosphorGreen
        state.mode == PowerMode.BYPASS_PPS -> ObsidianTokens.CollimatedAmber
        state.mode == PowerMode.ECO_15W -> ObsidianTokens.CollimatedAmber
        else -> ObsidianTokens.AerospaceOrange
    }

    val snapshot = remember(tickVersion) {
        PowerRingSnapshot(
            watts = wattsBuf.copyOf(),
            volts = voltsBuf.copyOf(),
            currentMa = maBuf.copyOf(),
            tempsC = tempBuf.copyOf(),
            count = sampleCount,
            version = tickVersion
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianTokens.Chassis)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // TOP HEADER
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(accent))
                Spacer(modifier = Modifier.width(10.dp))
                Text(text = "PowerTile", style = ObsidianTokens.UiTitle, color = ObsidianTokens.TextPrimary)
            }
            val bridgeOk = state.bridgeBackend == BridgeBackend.HELPER_AIDL
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (bridgeOk) ObsidianTokens.PhosphorGreen.copy(alpha = 0.12f) else ObsidianTokens.CollimatedAmber.copy(alpha = 0.14f))
                    .border(
                        1.dp,
                        if (bridgeOk) ObsidianTokens.PhosphorGreen.copy(alpha = 0.45f) else ObsidianTokens.CollimatedAmber.copy(alpha = 0.5f),
                        RoundedCornerShape(8.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "v6.8 \u00B7 ${state.bridgeBackend.label}",
                    style = ObsidianTokens.MonoCaption,
                    color = if (bridgeOk) ObsidianTokens.PhosphorGreen else ObsidianTokens.CollimatedAmber
                )
            }
        }

        // HERO TELEMETRY INSTRUMENT CARD
        InstrumentCard {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.statusLine,
                        style = ObsidianTokens.UiSection,
                        color = accent
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(text = "%+.2f".format(state.watts), style = ObsidianTokens.MonoHero, color = ObsidianTokens.TextPrimary)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "W",
                            style = ObsidianTokens.MonoMetric.copy(fontSize = 20.sp),
                            color = ObsidianTokens.TextSecondary,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = state.railLabel,
                        style = ObsidianTokens.UiSub,
                        color = ObsidianTokens.TextSecondary
                    )
                }

                // Battery Arc Ring
                BatteryGaugeRing(
                    levelPct = state.levelPct,
                    accent = accent
                )
            }

            HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)

            // 4-COLUMN LIVE METRICS
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TelemetryCell("Voltage", "%.2fV".format(state.voltageV))
                TelemetryCell("Current", "%+.0fmA".format(state.currentMa))
                TelemetryCell(
                    "Temp",
                    "%.1f\u00B0C".format(state.tempC),
                    if (state.tempC >= 40f) ObsidianTokens.HazardCrimson else ObsidianTokens.TextPrimary
                )
                TelemetryCell(
                    "PMIC",
                    if (state.pmicBypassConfirmed) "LOCKED" else "0x%X".format(state.miscEvent),
                    if (state.pmicBypassConfirmed) ObsidianTokens.PhosphorGreen else ObsidianTokens.TextPrimary
                )
            }
        }

        // 3-MODE COMMAND DECK (WITH VECTOR ICONS & ASYNC IO DISPATCH)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val modes = listOf(PowerMode.FAST_45W, PowerMode.BYPASS_PPS, PowerMode.ECO_15W)
            modes.forEach { mode ->
                val selected = state.mode == mode
                val modeColor = when (mode) {
                    PowerMode.BYPASS_PPS -> ObsidianTokens.PhosphorGreen
                    PowerMode.ECO_15W -> ObsidianTokens.CollimatedAmber
                    PowerMode.FAST_45W -> ObsidianTokens.AerospaceOrange
                }
                val shape = RoundedCornerShape(14.dp)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(68.dp)
                        .clip(shape)
                        .background(if (selected) modeColor.copy(alpha = 0.16f) else ObsidianTokens.Panel)
                        .border(if (selected) 1.5.dp else 1.dp, if (selected) modeColor else ObsidianTokens.Hairline, shape)
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            scope.launch {
                                val (ok, updated, log) = withContext(Dispatchers.IO) {
                                    val res = PowerEngine.applyMode(context, mode, "tap")
                                    PowerKeeperService.sync(context, mode, state.plugged)
                                    Triple(res, PowerEngine.sample(context, autoHealUnplugged = false), PowerEngine.getLog(context))
                                }
                                state = updated
                                logText = log
                                if (ok) {
                                    feedbackBanner = null
                                    feedbackIsError = false
                                } else {
                                    feedbackBanner = "Bridge write failed \u2014 run Self-Test to verify PowerBridge"
                                    feedbackIsError = true
                                }
                            }
                        },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ModeVectorIcon(
                        mode = mode,
                        color = if (selected) modeColor else ObsidianTokens.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = mode.label,
                        style = ObsidianTokens.UiButton,
                        color = if (selected) modeColor else ObsidianTokens.TextSecondary
                    )
                }
            }
        }

        // CONFLICT / FEEDBACK BANNER
        val bannerText = state.conflictWarning ?: feedbackBanner
        if (bannerText != null) {
            val isWarn = state.conflictWarning != null || feedbackIsError
            val stripe = if (isWarn) ObsidianTokens.CollimatedAmber else ObsidianTokens.PhosphorGreen
            val shape = RoundedCornerShape(12.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(stripe.copy(alpha = 0.10f))
                    .border(1.dp, stripe.copy(alpha = 0.45f), shape)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(stripe))
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(text = bannerText, style = ObsidianTokens.UiSub, color = ObsidianTokens.TextPrimary)
                }
                if (state.hasProtectConflict) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(stripe.copy(alpha = 0.22f))
                            .clickable {
                                scope.launch {
                                    val fixed = withContext(Dispatchers.IO) {
                                        PowerEngine.markSelfWrite()
                                        PowerEngine.bridge(context).writeGlobalInt("protect_battery", 0)
                                    }
                                    if (fixed) {
                                        refreshAsync()
                                    } else {
                                        onOpenBatteryProtect()
                                    }
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(text = "Fix", style = ObsidianTokens.UiButton, color = stripe)
                    }
                }
            }
        }

        // LIVE 120HZ OSCILLOSCOPE CARD
        PowerOscilloscope(snapshot = snapshot, accentColor = accent)

        // QUICK TILES & USB REVERSE
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionPill("Pin Power Tile", Modifier.weight(1f)) { onPinPowerTile() }
            ActionPill("Pin USB Tile", Modifier.weight(1f)) { onPinUsbTile() }
            ActionPill("USB Role", Modifier.weight(0.85f)) { onOpenUsbRole() }
        }

        // BYPASS STABILITY CARD
        SectionTitle("Bypass Stability")
        InstrumentCard {
            ToggleRow(
                title = "One UI anti-shift lock",
                subtitle = "Blocks ~19s resets \u00B7 Blocked: ${state.blockedResets}",
                checked = state.antiShiftEnabled,
                accent = ObsidianTokens.PhosphorGreen
            ) {
                PowerEngine.setAntiShiftEnabled(context, it)
                refreshAsync()
            }
            HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
            ToggleRow(
                title = "Auto-heal PMIC dropout",
                subtitle = "Bounded 0 \u2192 4s \u2192 1 pulse \u00B7 Heals: ${state.healCount}",
                checked = state.autoHealEnabled,
                accent = ObsidianTokens.PhosphorGreen
            ) {
                PowerEngine.setAutoHealEnabled(context, it)
                refreshAsync()
            }
            HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
            ToggleRow(
                title = "Restore 45W on unplug",
                subtitle = "Safely exits bypass + Stage B snapshot after 3s debounce",
                checked = state.restoreOnUnplug,
                accent = ObsidianTokens.AerospaceOrange
            ) {
                PowerEngine.setRestoreOnUnplug(context, it)
                refreshAsync()
            }
            HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
            ToggleRow(
                title = "Universal Stage B bypass",
                subtitle = "All-charger fallback via Battery Protection \u00B7 WSS: ${if (state.hasWriteSecureSettings) "READY" else "GRANT VIA ADB"}",
                checked = state.stageBEnabled,
                accent = ObsidianTokens.PhosphorGreen
            ) {
                PowerEngine.setStageBEnabled(context, it)
                refreshAsync()
            }
            HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
            ToggleRow(
                title = "Thermal shield (45\u00B0C)",
                subtitle = "Warns at 43\u00B0C \u00B7 auto-engages bypass at 45\u00B0C (0.5\u00B0C hysteresis)",
                checked = state.thermalShieldEnabled,
                accent = ObsidianTokens.CollimatedAmber
            ) {
                PowerEngine.setThermalShieldEnabled(context, it)
                PowerKeeperService.sync(context, state.mode, state.plugged)
                refreshAsync()
            }
        }

        // AUTOMATION & CHARGE CAPS CARD
        SectionTitle("Automation & Charge Caps")
        InstrumentCard {
            ToggleRow(
                title = "Auto-bypass at threshold",
                subtitle = "Engages PD Bypass automatically at ${state.autoBypassPct}%",
                checked = state.autoBypassEnabled,
                accent = ObsidianTokens.PhosphorGreen
            ) {
                PowerEngine.setAutoBypassEnabled(context, it)
                PowerKeeperService.sync(context, state.mode, state.plugged)
                refreshAsync()
            }
            StepperRow(
                label = "Trigger level",
                valueText = "${state.autoBypassPct}%",
                onMinus = { PowerEngine.setAutoBypassPct(context, state.autoBypassPct - 5); refreshAsync() },
                onPlus = { PowerEngine.setAutoBypassPct(context, state.autoBypassPct + 5); refreshAsync() }
            )
            HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
            ToggleRow(
                title = "Hard charge ceiling",
                subtitle = "Latches bypass at ${state.hardCapPct}% battery",
                checked = state.hardCapEnabled,
                accent = ObsidianTokens.CollimatedAmber
            ) {
                PowerEngine.setHardCapEnabled(context, it)
                PowerKeeperService.sync(context, state.mode, state.plugged)
                refreshAsync()
            }
            StepperRow(
                label = "Ceiling level",
                valueText = "${state.hardCapPct}%",
                onMinus = { PowerEngine.setHardCapPct(context, state.hardCapPct - 1); refreshAsync() },
                onPlus = { PowerEngine.setHardCapPct(context, state.hardCapPct + 1); refreshAsync() }
            )
            HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
            StepperRow(
                label = "USB reverse-charge floor guard",
                valueText = if (state.floorGuardPct == 0) "OFF" else "${state.floorGuardPct}%",
                onMinus = { PowerEngine.setFloorGuardPct(context, state.floorGuardPct - 5); refreshAsync() },
                onPlus = { PowerEngine.setFloorGuardPct(context, state.floorGuardPct + 5); refreshAsync() }
            )
        }

        // NOTIFICATION-TO-POP-UP DEFAULT CARD
        var notifTick by remember { mutableIntStateOf(0) }
        val notifMode = remember(notifTick) { NotifPopupPrefs.getMode(context) }
        val smartBanner = remember(notifTick) { NotifPopupPrefs.isSmartBannerEnabled(context) }
        val interceptShade = remember(notifTick) { NotifPopupPrefs.isInterceptShadeEnabled(context) }
        val listenerOk = remember(notifTick) { NotifPopupEngine.isNotificationListenerEnabled(context) }
        val overlayOk = remember(notifTick) { NotifPopupEngine.isOverlayPermissionGranted(context) }
        val lastNotifEvt = remember(notifTick) { NotifPopupPrefs.getLastEvent(context) }
        val popCount = remember(notifTick) { NotifPopupPrefs.getPopupCount(context) }
        val fullCount = remember(notifTick) { NotifPopupPrefs.getFullCount(context) }

        SectionTitle("Notification Pop-Up Default")
        InstrumentCard {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NotifOpenMode.entries.forEach { m ->
                    ActionPill(
                        label = m.shortLabel,
                        modifier = Modifier.weight(1f),
                        primary = notifMode == m
                    ) {
                        NotifPopupPrefs.setMode(context, m)
                        if (m == NotifOpenMode.OFF) NotifPopupOverlayHud.dismiss()
                        notifTick++
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
            ToggleRow(
                title = "Smart Pop-Up Banner",
                subtitle = "Tap notification = Freeform Pop-Up (default) \u00B7 tap Full = Full Screen",
                checked = smartBanner,
                accent = ObsidianTokens.PhosphorGreen
            ) {
                NotifPopupPrefs.setSmartBannerEnabled(context, it)
                notifTick++
            }
            HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
            ToggleRow(
                title = "Intercept Notification Shade Taps",
                subtitle = "Converts native shade taps to Pop-Up with 1-tap Expand Full pill",
                checked = interceptShade,
                accent = ObsidianTokens.PhosphorGreen
            ) {
                NotifPopupPrefs.setInterceptShadeEnabled(context, it)
                notifTick++
            }
            HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(
                    text = "Listener: ${if (listenerOk) "BOUND" else "GRANT"}  \u00B7  Overlay: ${if (overlayOk) "READY" else "GRANT"}  \u00B7  Pop-Ups: $popCount  \u00B7  Full: $fullCount",
                    style = ObsidianTokens.MonoCaption,
                    color = if (listenerOk && overlayOk) ObsidianTokens.PhosphorGreen else ObsidianTokens.CollimatedAmber
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = lastNotifEvt,
                    style = ObsidianTokens.UiSub,
                    color = ObsidianTokens.TextSecondary
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ActionPill("Pin Notif Tile", Modifier.weight(1f), primary = true) { onPinNotifTile() }
                if (!listenerOk) {
                    ActionPill("Grant Listener", Modifier.weight(1f)) {
                        runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    }
                } else if (!overlayOk) {
                    ActionPill("Grant Overlay", Modifier.weight(1f)) {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                            )
                        }
                    }
                }
            }
        }

                // ON-DEMAND ACCESSIBILITY (DEX TURBO) CARD
        var a11yRefreshTick by remember { mutableIntStateOf(0) }
        val autoArmOn = remember(a11yRefreshTick) { A11yOnDemandEngine.isAutoArmEnabled(context) }
        val activeA11yCount = remember(a11yRefreshTick) { A11yOnDemandEngine.getActiveCount(context) }
        SectionTitle("On-Demand Accessibility (DeX Turbo \u00B7 $activeA11yCount active)")
        InstrumentCard {
            ToggleRow(
                title = "Auto-arm on app launch",
                subtitle = "Enables ClosePaw / OpenCyvis / Noir / Nabla only while open, auto-disarms 30s after",
                checked = autoArmOn,
                accent = ObsidianTokens.PhosphorGreen
            ) { enabled ->
                A11yOnDemandEngine.setAutoArmEnabled(context, enabled)
                PowerKeeperService.sync(context, state.mode, state.plugged)
                a11yRefreshTick++
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ActionPill("Apply Lean DeX Now", Modifier.weight(1f), primary = true) {
                    A11yOnDemandEngine.applyLeanDexNow(context)
                    a11yRefreshTick++
                }
            }
            A11yOnDemandEngine.MANAGED_SERVICES.forEach { svc ->
                val isOn = remember(a11yRefreshTick) { A11yOnDemandEngine.isServiceEnabled(context, svc.component) }
                HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
                ToggleRow(
                    title = svc.label,
                    subtitle = svc.subtitle,
                    checked = isOn,
                    accent = ObsidianTokens.AerospaceOrange
                ) { checked ->
                    A11yOnDemandEngine.setServiceEnabled(context, svc.component, checked, pinManual = true, key = svc.key)
                    a11yRefreshTick++
                }
            }
        }

        // DIAGNOSTICS & ENGINE LOG CARD
        SectionTitle("Diagnostics & Engine Log")
        InstrumentCard {
            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ActionPill("Self-Test", Modifier.weight(1f), primary = true) {
                    scope.launch {
                        val (result, updated, log) = withContext(Dispatchers.IO) {
                            val r = PowerEngine.runSelfTest(context)
                            Triple(r, PowerEngine.sample(context, autoHealUnplugged = false), PowerEngine.getLog(context))
                        }
                        state = updated
                        logText = log
                        feedbackBanner = result
                        feedbackIsError = !result.contains("PASS")
                    }
                }
                ActionPill(if (showLog) "Hide Log" else "Log", Modifier.weight(0.85f)) {
                    showLog = !showLog
                    refreshAsync()
                }
                ActionPill("Copy", Modifier.weight(0.75f)) {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("PowerTile Log", PowerEngine.getLog(context)))
                    feedbackBanner = "Engine log copied to clipboard"
                    feedbackIsError = false
                }
                ActionPill("Clear", Modifier.weight(0.75f)) {
                    PowerEngine.clearLog(context)
                    refreshAsync()
                }
            }

            if (showLog) {
                HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianTokens.Chassis.copy(alpha = 0.65f))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = logText.ifBlank { "No events recorded yet. Tap Self-Test or switch modes." },
                        style = ObsidianTokens.MonoCaption,
                        color = ObsidianTokens.TextSecondary
                    )
                }
            }
        }

        // FOOTER FLAGS
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "pt=${state.passThroughFlag}  sfc=${state.sfcFlag}  afc=${state.afcFlag}  prot=${state.protectBatteryFlag}",
                style = ObsidianTokens.MonoCaption,
                color = ObsidianTokens.TextMuted
            )
            Text(text = "vc=680", style = ObsidianTokens.MonoCaption, color = ObsidianTokens.TextMuted)
        }
    }
}

@Composable
private fun InstrumentCard(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ObsidianTokens.Panel)
            .border(1.dp, ObsidianTokens.Hairline, shape),
        content = content
    )
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title.uppercase(),
        style = ObsidianTokens.UiSection,
        color = ObsidianTokens.TextMuted,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp)
    )
}

@Composable
private fun BatteryGaugeRing(levelPct: Int, accent: Color) {
    Box(modifier = Modifier.size(72.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 5.5.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = ObsidianTokens.Hairline,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            val sweep = (levelPct.coerceIn(0, 100) / 100f) * 360f
            drawArc(
                color = accent,
                startAngle = -90f,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "$levelPct%",
                style = ObsidianTokens.MonoMetric.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                color = ObsidianTokens.TextPrimary
            )
        }
    }
}

@Composable
private fun ModeVectorIcon(mode: PowerMode, color: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (mode) {
            PowerMode.FAST_45W -> {
                val bolt = Path().apply {
                    moveTo(w * 0.56f, h * 0.08f)
                    lineTo(w * 0.22f, h * 0.54f)
                    lineTo(w * 0.48f, h * 0.54f)
                    lineTo(w * 0.42f, h * 0.92f)
                    lineTo(w * 0.78f, h * 0.44f)
                    lineTo(w * 0.52f, h * 0.44f)
                    close()
                }
                drawPath(bolt, color = color, style = stroke)
            }
            PowerMode.BYPASS_PPS -> {
                // Direct rail bypass: straight rail with bypass loop arrow
                drawLine(color, Offset(w * 0.10f, h * 0.50f), Offset(w * 0.90f, h * 0.50f), strokeWidth = 1.9.dp.toPx(), cap = StrokeCap.Round)
                drawLine(color, Offset(w * 0.68f, h * 0.28f), Offset(w * 0.90f, h * 0.50f), strokeWidth = 1.9.dp.toPx(), cap = StrokeCap.Round)
                drawLine(color, Offset(w * 0.68f, h * 0.72f), Offset(w * 0.90f, h * 0.50f), strokeWidth = 1.9.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(color = color, radius = 2.6.dp.toPx(), center = Offset(w * 0.26f, h * 0.50f))
            }
            PowerMode.ECO_15W -> {
                // Cool thermal / eco shield wave
                val arc = Path().apply {
                    moveTo(w * 0.20f, h * 0.74f)
                    cubicTo(w * 0.20f, h * 0.25f, w * 0.52f, h * 0.16f, w * 0.84f, h * 0.18f)
                    cubicTo(w * 0.80f, h * 0.56f, w * 0.62f, h * 0.80f, w * 0.20f, h * 0.74f)
                }
                drawPath(arc, color = color, style = stroke)
                drawLine(color, Offset(w * 0.20f, h * 0.78f), Offset(w * 0.56f, h * 0.44f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun TelemetryCell(label: String, value: String, valueColor: Color = ObsidianTokens.TextPrimary) {
    Column {
        Text(text = label, style = ObsidianTokens.UiSub.copy(fontSize = 11.sp), color = ObsidianTokens.TextMuted)
        Spacer(modifier = Modifier.height(3.dp))
        Text(text = value, style = ObsidianTokens.MonoMetric.copy(fontSize = 14.sp), color = valueColor)
    }
}

@Composable
private fun ActionPill(label: String, modifier: Modifier = Modifier, primary: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .height(40.dp)
            .clip(shape)
            .background(if (primary) ObsidianTokens.PhosphorGreen.copy(alpha = 0.15f) else ObsidianTokens.Elevated)
            .border(
                1.dp,
                if (primary) ObsidianTokens.PhosphorGreen.copy(alpha = 0.55f) else ObsidianTokens.Hairline,
                shape
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = ObsidianTokens.UiButton,
            color = if (primary) ObsidianTokens.PhosphorGreen else ObsidianTokens.TextPrimary
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    accent: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = ObsidianTokens.UiBody, color = ObsidianTokens.TextPrimary)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtitle, style = ObsidianTokens.UiSub, color = ObsidianTokens.TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ObsidianTokens.Chassis,
                checkedTrackColor = accent,
                uncheckedThumbColor = ObsidianTokens.TextSecondary,
                uncheckedTrackColor = ObsidianTokens.Elevated,
                uncheckedBorderColor = ObsidianTokens.Hairline
            )
        )
    }
}

@Composable
private fun StepperRow(label: String, valueText: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = ObsidianTokens.UiSub, color = ObsidianTokens.TextSecondary)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianTokens.Elevated)
                    .border(1.dp, ObsidianTokens.Hairline, RoundedCornerShape(10.dp))
                    .clickable(onClick = onMinus),
                contentAlignment = Alignment.Center
            ) {
                Text("\u2212", style = ObsidianTokens.MonoMetric.copy(fontSize = 18.sp), color = ObsidianTokens.TextPrimary)
            }
            Text(
                text = valueText,
                style = ObsidianTokens.MonoMetric,
                color = ObsidianTokens.TextPrimary,
                modifier = Modifier.width(46.dp)
            )
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianTokens.Elevated)
                    .border(1.dp, ObsidianTokens.Hairline, RoundedCornerShape(10.dp))
                    .clickable(onClick = onPlus),
                contentAlignment = Alignment.Center
            ) {
                Text("+", style = ObsidianTokens.MonoMetric.copy(fontSize = 18.sp), color = ObsidianTokens.TextPrimary)
            }
        }
    }
}

