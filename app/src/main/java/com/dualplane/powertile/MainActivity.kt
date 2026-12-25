package com.dualplane.powertile

import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
                    onRequestAddTile = { requestAddQuickSettingsTile() }
                )
            }
        }
    }

    private fun requestAddQuickSettingsTile() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sbm = getSystemService(StatusBarManager::class.java)
            sbm?.requestAddTileService(
                ComponentName(this, PowerModeTileService::class.java),
                "Power Mode",
                Icon.createWithResource(this, R.drawable.ic_qs_bypass),
                mainExecutor
            ) { }
        }
    }
}

@Composable
private fun PowerConsoleScreen(
    onRequestAddTile: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current

    var state by remember { mutableStateOf(PowerState()) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }

    val capacity = 120
    val wattsBuf = remember { FloatArray(capacity) }
    val voltsBuf = remember { FloatArray(capacity) }
    val maBuf = remember { FloatArray(capacity) }
    val tempBuf = remember { FloatArray(capacity) }
    var sampleCount by remember { mutableIntStateOf(0) }
    var tickVersion by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        while (true) {
            val s = withContext(Dispatchers.IO) {
                PowerEngine.sample(context, autoHealUnplugged = true)
            }
            state = s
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
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "DUALPLANE POWERTILE",
                    style = ObsidianTokens.MonoCaption.copy(fontWeight = FontWeight.Bold),
                    color = ObsidianTokens.TextPrimary
                )
            }
            Text(
                text = "v6.0 ? ${state.bridgeBackend.label}",
                style = ObsidianTokens.MonoCaption,
                color = if (state.bridgeBackend == BridgeBackend.HELPER_AIDL) {
                    ObsidianTokens.PhosphorGreen
                } else {
                    ObsidianTokens.CollimatedAmber
                }
            )
        }

        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "%+.2f".format(state.watts),
                        style = ObsidianTokens.MonoHero,
                        color = accent
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "W",
                        style = ObsidianTokens.MonoMetric.copy(fontSize = 20.sp),
                        color = ObsidianTokens.TextSecondary,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "${state.levelPct}%",
                        style = ObsidianTokens.MonoMetric.copy(fontSize = 22.sp),
                        color = ObsidianTokens.TextPrimary
                    )
                    Text(
                        text = if (state.plugged) "USB-PD PLUGGED" else "ON BATTERY",
                        style = ObsidianTokens.MonoCaption,
                        color = ObsidianTokens.TextSecondary
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = state.statusLine,
                style = ObsidianTokens.MonoCaption,
                color = accent
            )
        }

        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianTokens.Panel)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TelemetryCell("VOLT", "%.2fV".format(state.voltageV))
            TelemetryCell("CURR", "%+.0fmA".format(state.currentMa))
            TelemetryCell("TEMP", "%.1f?C".format(state.tempC), if (state.tempC >= 41f) ObsidianTokens.HazardCrimson else ObsidianTokens.TextPrimary)
            TelemetryCell("PMIC", if (state.pmicBypassConfirmed) "LOCKED" else "0x%X".format(state.miscEvent))
        }

        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)

        PowerOscilloscope(
            snapshot = snapshot,
            accentColor = accent,
            modifier = Modifier.weight(1f)
        )

        HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)

        val bannerText = state.conflictWarning ?: feedbackBanner
        if (bannerText != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianTokens.ActiveModule)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(ObsidianTokens.HazardCrimson)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = bannerText,
                    style = ObsidianTokens.MonoCaption,
                    color = ObsidianTokens.TextPrimary
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = ObsidianTokens.Hairline)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianTokens.Chassis)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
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
                            .border(
                                width = if (selected) 1.dp else 0.5.dp,
                                color = if (selected) modeColor else ObsidianTokens.Hairline,
                                shape = shape
                            )
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                val ok = PowerEngine.applyMode(context, mode)
                                PowerKeeperService.sync(context, mode, state.plugged)
                                state = PowerEngine.sample(context, autoHealUnplugged = false)
                                feedbackBanner = if (ok) {
                                    null
                                } else {
                                    "Bridge write failed ? install DualPlanePowerTile-Helper-v6.0.0.apk"
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = mode.label,
                            style = ObsidianTokens.MonoCaption.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selected) modeColor else ObsidianTokens.TextSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "FLAGS pt=${state.passThroughFlag} sfc=${state.sfcFlag} afc=${state.afcFlag} relocks=${state.relockCount}",
                    style = ObsidianTokens.MonoCaption,
                    color = ObsidianTokens.TextMuted
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Text(
                        text = "+ ADD QS TILE",
                        style = ObsidianTokens.MonoCaption.copy(fontWeight = FontWeight.Bold),
                        color = ObsidianTokens.TextPrimary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .border(0.5.dp, ObsidianTokens.Hairline, RoundedCornerShape(4.dp))
                            .clickable { onRequestAddTile() }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryCell(
    label: String,
    value: String,
    valueColor: Color = ObsidianTokens.TextPrimary
) {
    Column {
        Text(
            text = label,
            style = ObsidianTokens.MonoCaption.copy(fontSize = 10.sp),
            color = ObsidianTokens.TextMuted
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = ObsidianTokens.MonoMetric,
            color = valueColor
        )
    }
}
