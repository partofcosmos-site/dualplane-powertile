package com.dualplane.powertile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object ObsidianTokens {
    val Chassis = Color(0xFF07080B)
    val Panel = Color(0xFF0C0E14)
    val ActiveModule = Color(0xFF12161F)
    val Hairline = Color(0xFF1E2430)

    val TextPrimary = Color(0xFFE8ECF4)
    val TextSecondary = Color(0xFF8A94A6)
    val TextMuted = Color(0xFF566074)

    val PhosphorGreen = Color(0xFF00E575)
    val AerospaceOrange = Color(0xFFFF5500)
    val CollimatedAmber = Color(0xFFFFB800)
    val HazardCrimson = Color(0xFFFF2E4C)

    val MonoHero = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 46.sp,
        lineHeight = 50.sp,
        letterSpacing = (-1.5).sp,
        fontFeatureSettings = "tnum"
    )

    val MonoMetric = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum"
    )

    val MonoCaption = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.6.sp,
        fontFeatureSettings = "tnum"
    )
}

private val ObsidianColorScheme = darkColorScheme(
    primary = ObsidianTokens.PhosphorGreen,
    secondary = ObsidianTokens.AerospaceOrange,
    tertiary = ObsidianTokens.CollimatedAmber,
    error = ObsidianTokens.HazardCrimson,
    background = ObsidianTokens.Chassis,
    surface = ObsidianTokens.Chassis,
    surfaceVariant = ObsidianTokens.Panel,
    outlineVariant = ObsidianTokens.Hairline,
    onBackground = ObsidianTokens.TextPrimary,
    onSurface = ObsidianTokens.TextPrimary,
    onSurfaceVariant = ObsidianTokens.TextSecondary
)

@Composable
fun PowerTileTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ObsidianColorScheme,
        content = content
    )
}
