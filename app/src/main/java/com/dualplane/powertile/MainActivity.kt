package com.dualplane.powertile

import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
                    onOpenUsbRole = { openUsbRoleSettings() }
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
}

@Composable
private fun PowerConsoleScreen(
    onPinPowerTile: () -> Unit,
    onPinUsbTile: () -> Unit,
    onOpenUsbRole: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scroll = rememberScrollState()

    var state by remember { mutableStateOf(PowerState()) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }
    var showLog by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }

    val capacity = 120
    val wattsBuf = remember { FloatArray(capacity) }
    val voltsBuf = remember { FloatArray(capacity) }
    val maBuf = remember { FloatArray(capacity) }
    val tempBuf = remember { FloatArray(capacity) }
    var sampleCount by remember { mutableIntStateOf(0) }
    var tickVersion by remember { mutableLongStateOf(0L) }

    fun refreshNow() {
        state = PowerEngine.sample(context, autoHealUnplugged = false)
        logText = PowerEngine.getLog(context)
    }

    LaunchedEffect(Unit) {
        while (true) {
            val s = withContext(Dispatchers.IO) { PowerEngine.sample(context, autoHealUnplugged = true) }
            state = s
            logText = PowerEngine.getLog(context)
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
    ) {
        // 00 // HEADER BAR
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(accent))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "DUALPLANE POWERTILE",
                    style = ObsidianTokens.MonoCaption.copy(fontWeight = FontWeight.Bold),
                    color = ObsidianTokens.TextPrimary
                )
            }
            Text(
                text = "v6.1 ? ${state.bridgeBackend.label}",
                style = ObsidianTokens.MonoCaption,
                color = if (state.bridgeBackend == BridgeBackend.HELPER_AIDL) ObsidianTokens.PhosphorGreen else ObsidianTokens.CollimatedAmber
            )
        }

        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)

        // 01 // HERO WATTS READOUT
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(text = "%+.2f".format(state.watts), style = ObsidianTokens.MonoHero, color = accent)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "W",
                        style = ObsidianTokens.MonoMetric.copy(fontSize = 20.sp),
                        color = ObsidianTokens.TextSecondary,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(text = "${state.levelPct}%", style = ObsidianTokens.MonoMetric.copy(fontSize = 22.sp), color = ObsidianTokens.TextPrimary)
                    Text(text = state.railLabel, style = ObsidianTokens.MonoCaption, color = ObsidianTokens.TextSecondary)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = state.statusLine, style = ObsidianTokens.MonoCaption, color = accent)
        }

        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)

        // 02 // COMPACT INLINE TELEMETRY RIBBON
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianTokens.Panel)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TelemetryCell("VOLT", "%.2fV".format(state.voltageV))
            TelemetryCell("CURR", "%+.0fmA".format(state.currentMa))
            TelemetryCell("AVG", "%+.0fmA".format(state.avgCurrentMa))
            TelemetryCell("TEMP", "%.1f?C".format(state.tempC), if (state.tempC >= 41f) ObsidianTokens.HazardCrimson else ObsidianTokens.TextPrimary)
            TelemetryCell("PMIC", if (state.pmicBypassConfirmed) "LOCK" else "0x%X".format(state.miscEvent))
        }

        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)

        // 03 // 120HZ ZERO-ALLOCATION TOUCH-TO-SCRUB OSCILLOSCOPE
        PowerOscilloscope(snapshot = snapshot, accentColor = accent)

        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)

        // CONFLICT / FEEDBACK BANNER
        val bannerText = state.conflictWarning ?: feedbackBanner
        if (bannerText != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianTokens.ActiveModule)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(ObsidianTokens.HazardCrimson))
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = bannerText, style = ObsidianTokens.MonoCaption, color = ObsidianTokens.TextPrimary)
            }
            HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
        }

        // 04 // CONNECTED 3-MODE COMMAND SPINE
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val modes = listOf(PowerMode.FAST_45W, PowerMode.BYPASS_PPS, PowerMode.ECO_15W)
                modes.forEachIndexed { index, mode ->
                    val selected = state.mode == mode
                    val shape = when (index) {
                        0 -> RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp, topEnd = 3.dp, bottomEnd = 3.dp)
                        modes.lastIndex -> RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp, topEnd = 12.dp, bottomEnd = 12.dp)
                        else -> RoundedCornerShape(3.dp)
                    }
                    val modeColor = when (mode) {
                        PowerMode.BYPASS_PPS -> ObsidianTokens.PhosphorGreen
                        PowerMode.ECO_15W -> ObsidianTokens.CollimatedAmber
                        PowerMode.FAST_45W -> ObsidianTokens.AerospaceOrange
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .clip(shape)
                            .background(if (selected) modeColor.copy(alpha = 0.16f) else ObsidianTokens.Panel)
                            .border(if (selected) 1.dp else 0.5.dp, if (selected) modeColor else ObsidianTokens.Hairline, shape)
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                val ok = PowerEngine.applyMode(context, mode, "tap")
                                PowerKeeperService.sync(context, mode, state.plugged)
                                refreshNow()
                                feedbackBanner = if (ok) null else "Bridge write failed ? verify PowerBridge helper"
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = mode.label,
                            style = ObsidianTokens.MonoCaption.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
                            color = if (selected) modeColor else ObsidianTokens.TextSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // QUICK SETTINGS & USB REVERSE ACTION STRIP
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ActionChip("+ POWER TILE", Modifier.weight(1f)) { onPinPowerTile() }
                ActionChip("+ USB REVERSE", Modifier.weight(1f)) { onPinUsbTile() }
                ActionChip("USB ROLE", Modifier.weight(1f)) { onOpenUsbRole() }
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)

        // 05 // BYPASS STABILITY STACK
        SectionHeader("02 // BYPASS STABILITY")
        ToggleRow(
            title = "One UI anti-shift lock",
            subtitle = "Blocks ~19s pass_through resets ? Blocked: ${state.blockedResets}",
            checked = state.antiShiftEnabled,
            accent = ObsidianTokens.PhosphorGreen
        ) {
            PowerEngine.setAntiShiftEnabled(context, it)
            refreshNow()
        }
        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
        ToggleRow(
            title = "Auto-heal PMIC dropout",
            subtitle = "Bounded 0 ? 4s ? 1 pulse ? Heals: ${state.healCount}",
            checked = state.autoHealEnabled,
            accent = ObsidianTokens.PhosphorGreen
        ) {
            PowerEngine.setAutoHealEnabled(context, it)
            refreshNow()
        }
        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
        ToggleRow(
            title = "Restore 45W on unplug",
            subtitle = "Resets safely after 3s PPS disconnect debounce",
            checked = state.restoreOnUnplug,
            accent = ObsidianTokens.AerospaceOrange
        ) {
            PowerEngine.setRestoreOnUnplug(context, it)
            refreshNow()
        }

        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)

        // 06 // AUTOMATION & CHARGE CAPS
        SectionHeader("03 // AUTOMATION & CHARGE CAPS")
        ToggleRow(
            title = "Auto-bypass at threshold",
            subtitle = "Engages PD Bypass automatically at ${state.autoBypassPct}%",
            checked = state.autoBypassEnabled,
            accent = ObsidianTokens.PhosphorGreen
        ) {
            PowerEngine.setAutoBypassEnabled(context, it)
            PowerKeeperService.sync(context, state.mode, state.plugged)
            refreshNow()
        }
        StepperRow(
            label = "Trigger level",
            valueText = "${state.autoBypassPct}%",
            onMinus = { PowerEngine.setAutoBypassPct(context, state.autoBypassPct - 5); refreshNow() },
            onPlus = { PowerEngine.setAutoBypassPct(context, state.autoBypassPct + 5); refreshNow() }
        )
        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
        ToggleRow(
            title = "Hard charge ceiling",
            subtitle = "Latches bypass at ${state.hardCapPct}% ceiling",
            checked = state.hardCapEnabled,
            accent = ObsidianTokens.CollimatedAmber
        ) {
            PowerEngine.setHardCapEnabled(context, it)
            PowerKeeperService.sync(context, state.mode, state.plugged)
            refreshNow()
        }
        StepperRow(
            label = "Ceiling level",
            valueText = "${state.hardCapPct}%",
            onMinus = { PowerEngine.setHardCapPct(context, state.hardCapPct - 1); refreshNow() },
            onPlus = { PowerEngine.setHardCapPct(context, state.hardCapPct + 1); refreshNow() }
        )
        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
        StepperRow(
            label = "USB reverse-charge floor guard",
            valueText = if (state.floorGuardPct == 0) "OFF" else "${state.floorGuardPct}%",
            onMinus = { PowerEngine.setFloorGuardPct(context, state.floorGuardPct - 5); refreshNow() },
            onPlus = { PowerEngine.setFloorGuardPct(context, state.floorGuardPct + 5); refreshNow() }
        )

        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)

        // 07 // DIAGNOSTICS & ENGINE LOG
        SectionHeader("04 // DIAGNOSTICS & ENGINE LOG")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ActionChip("SELF-TEST", Modifier.weight(1f)) {
                feedbackBanner = PowerEngine.runSelfTest(context)
                refreshNow()
            }
            ActionChip(if (showLog) "HIDE LOG" else "SHOW LOG", Modifier.weight(1f)) {
                showLog = !showLog
                refreshNow()
            }
            ActionChip("COPY LOG", Modifier.weight(1f)) {
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("PowerTile Log", PowerEngine.getLog(context)))
                feedbackBanner = "Engine log copied to clipboard"
            }
            ActionChip("CLEAR", Modifier.weight(0.8f)) {
                PowerEngine.clearLog(context)
                refreshNow()
            }
        }

        if (showLog) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianTokens.Panel)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    text = logText.ifBlank { "No events recorded yet. Run SELF-TEST or switch modes." },
                    style = ObsidianTokens.MonoCaption,
                    color = ObsidianTokens.TextSecondary
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "FLAGS pt=${state.passThroughFlag} sfc=${state.sfcFlag} afc=${state.afcFlag} prot=${state.protectBatteryFlag}",
                style = ObsidianTokens.MonoCaption,
                color = ObsidianTokens.TextMuted
            )
            Text(text = "vc=610", style = ObsidianTokens.MonoCaption, color = ObsidianTokens.TextMuted)
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = ObsidianTokens.MonoCaption.copy(fontWeight = FontWeight.Bold),
        color = ObsidianTokens.TextMuted,
        modifier = Modifier
            .fillMaxWidth()
            .background(ObsidianTokens.Panel)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
private fun TelemetryCell(label: String, value: String, valueColor: Color = ObsidianTokens.TextPrimary) {
    Column {
        Text(text = label, style = ObsidianTokens.MonoCaption.copy(fontSize = 10.sp), color = ObsidianTokens.TextMuted)
        Spacer(modifier = Modifier.height(2.dp))
        Text(text = value, style = ObsidianTokens.MonoMetric.copy(fontSize = 14.sp), color = valueColor)
    }
}

@Composable
private fun ActionChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(ObsidianTokens.Panel)
            .border(0.5.dp, ObsidianTokens.Hairline, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text = label, style = ObsidianTokens.MonoCaption.copy(fontWeight = FontWeight.Bold), color = ObsidianTokens.TextPrimary)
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
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = ObsidianTokens.MonoMetric.copy(fontSize = 14.sp), color = ObsidianTokens.TextPrimary)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtitle, style = ObsidianTokens.MonoCaption, color = ObsidianTokens.TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ObsidianTokens.Chassis,
                checkedTrackColor = accent,
                uncheckedThumbColor = ObsidianTokens.TextSecondary,
                uncheckedTrackColor = ObsidianTokens.ActiveModule,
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
            .background(ObsidianTokens.Panel)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = ObsidianTokens.MonoCaption, color = ObsidianTokens.TextSecondary)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(ObsidianTokens.ActiveModule)
                    .border(0.5.dp, ObsidianTokens.Hairline, RoundedCornerShape(6.dp))
                    .clickable(onClick = onMinus),
                contentAlignment = Alignment.Center
            ) {
                Text("-", style = ObsidianTokens.MonoMetric, color = ObsidianTokens.TextPrimary)
            }
            Text(text = valueText, style = ObsidianTokens.MonoMetric, color = ObsidianTokens.TextPrimary)
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(ObsidianTokens.ActiveModule)
                    .border(0.5.dp, ObsidianTokens.Hairline, RoundedCornerShape(6.dp))
                    .clickable(onClick = onPlus),
                contentAlignment = Alignment.Center
            ) {
                Text("+", style = ObsidianTokens.MonoMetric, color = ObsidianTokens.TextPrimary)
            }
        }
    }
}
