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
    val Panel = Color(0xFF0D1017)
    val Elevated = Color(0xFF141923)
    val Hairline = Color(0xFF202736)

    val TextPrimary = Color(0xFFF0F3F9)
    val TextSecondary = Color(0xFF94A0B8)
    val TextMuted = Color(0xFF616D85)

    val PhosphorGreen = Color(0xFF00E575)
    val AerospaceOrange = Color(0xFFFF5A1F)
    val CollimatedAmber = Color(0xFFFFB800)
    val HazardCrimson = Color(0xFFFF3B5C)

    // Geometric Sans-Serif for UI hierarchy, titles, labels, and actions
    val UiTitle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.2).sp
    )

    val UiSection = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.8.sp
    )

    val UiBody = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.5.sp,
        lineHeight = 19.sp
    )

    val UiSub = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )

    val UiButton = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp
    )

    // Precision tabular-nums Monospace strictly for live numeric telemetry & logs
    val MonoHero = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 48.sp,
        lineHeight = 52.sp,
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
        lineHeight = 15.sp,
        letterSpacing = 0.3.sp,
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
