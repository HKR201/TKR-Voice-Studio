package com.tkr.voicestudio.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class FontScalePreset(val scale: Float, val label: String) {
    SMALL(0.9f, "Small"),
    MEDIUM(1.0f, "Normal"),
    LARGE(1.2f, "Large")
}

@Immutable
data class StudioColors(
    val bg: Color,
    val surf: Color,
    val pill: Color,
    val acc: Color,
    val accContainer: Color,
    val txt: Color,
    val txt2: Color,
    val out: Color,
    val saveGreen: Color,
    val markAmber: Color,
    val cutRed: Color,
    val breathBlue: Color,
    val isDark: Boolean
)

val LightStudioColors = StudioColors(
    bg = Color(0xFFF5F6FA),
    surf = Color(0xFFFDFDFE),
    pill = Color(0xFFFFFFFF),
    acc = Color(0xFF3F51B5),
    accContainer = Color(0xFFE0E5FF),
    txt = Color(0xFF1C2030),
    txt2 = Color(0xFF59607A),
    out = Color(0x1A1C2030),
    saveGreen = Color(0xFF1F8A5B),
    markAmber = Color(0xFFC26A0A),
    cutRed = Color(0xFFC93B3B),
    breathBlue = Color(0xFF0284C7),
    isDark = false
)

val DarkStudioColors = StudioColors(
    bg = Color(0xFF12151C),
    surf = Color(0xFF1B202B),
    pill = Color(0xFF222836),
    acc = Color(0xFFB6C4FF),
    accContainer = Color(0xFF2A3660),
    txt = Color(0xFFE8ECF7),
    txt2 = Color(0xFF9BA4BE),
    out = Color(0x1CE8ECF7),
    saveGreen = Color(0xFF6EE7B7),
    markAmber = Color(0xFFFBBF24),
    cutRed = Color(0xFFFCA5A5),
    breathBlue = Color(0xFF7DD3FC),
    isDark = true
)

val LocalStudioColors = staticCompositionLocalOf { LightStudioColors }

/**
 * Myanmar Unicode-resilient typography:
 * - Standard UI & Cards: 1.55em line height
 * - Teleprompter Script: 1.65em line height
 * - Timestamps / Meters: 1.35em line height + tabular figures ("tnum")
 */
object StudioTextStyles {
    val teleprompter = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 18.sp,
        lineHeight = 1.65.em
    )

    val tabularTimestamp = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 1.35.em,
        fontFeatureSettings = "tnum"
    )

    val tabularTimerLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 1.35.em,
        fontFeatureSettings = "tnum"
    )
}

private val StudioTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 1.55.em
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 1.55.em
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 1.55.em
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 1.55.em
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 1.55.em
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 1.55.em
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 1.45.em
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 1.45.em
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 1.4.em
    )
)

@Composable
fun TkrVoiceStudioTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    fontScalePreset: FontScalePreset = FontScalePreset.MEDIUM,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val studioColors = if (darkTheme) DarkStudioColors else LightStudioColors
    val m3Scheme = if (darkTheme) {
        darkColorScheme(
            primary = studioColors.acc,
            onPrimary = Color(0xFF141B38),
            primaryContainer = studioColors.accContainer,
            onPrimaryContainer = studioColors.txt,
            background = studioColors.bg,
            onBackground = studioColors.txt,
            surface = studioColors.surf,
            onSurface = studioColors.txt,
            surfaceVariant = studioColors.pill,
            onSurfaceVariant = studioColors.txt2,
            outline = studioColors.out,
            error = studioColors.cutRed
        )
    } else {
        lightColorScheme(
            primary = studioColors.acc,
            onPrimary = Color.White,
            primaryContainer = studioColors.accContainer,
            onPrimaryContainer = studioColors.txt,
            background = studioColors.bg,
            onBackground = studioColors.txt,
            surface = studioColors.surf,
            onSurface = studioColors.txt,
            surfaceVariant = studioColors.pill,
            onSurfaceVariant = studioColors.txt2,
            outline = studioColors.out,
            error = studioColors.cutRed
        )
    }

    val baseDensity = LocalDensity.current
    val scaledDensity = Density(
        density = baseDensity.density,
        fontScale = baseDensity.fontScale * fontScalePreset.scale
    )

    CompositionLocalProvider(
        LocalStudioColors provides studioColors,
        LocalDensity provides scaledDensity
    ) {
        MaterialTheme(
            colorScheme = m3Scheme,
            typography = StudioTypography,
            content = content
        )
    }
}
