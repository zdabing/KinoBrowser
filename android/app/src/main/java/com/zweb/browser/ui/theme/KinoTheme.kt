package com.zweb.browser.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

object KinoMotion {
    const val Fast = 120
    const val Standard = 180
    const val Emphasized = 240
    val Easing: Easing = FastOutSlowInEasing
}

object KinoRadius {
    val List = 16.dp
    val Card = 20.dp
    val Overlay = 28.dp
}

object KinoElevation {
    val Resting = 0.dp
    val Floating = 2.dp
    val Popover = 4.dp
}

enum class AppThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
}

enum class AppColorPalette(val label: String, val seedColor: Color?) {
    COBALT_DEFAULT("钴蓝默认", Color(0xFF246BFD)),
    MONET_DYNAMIC("动态取色", null),
    EMERALD("翠绿", Color(0xFF16A369)),
    VIOLET("星靛", Color(0xFF5B5CE6)),
    AMBER("琥珀", Color(0xFFE68A00)),
    CRIMSON("绯红", Color(0xFFE53950));

    companion object {
        fun fromStored(raw: String?): AppColorPalette = when (raw) {
            null, "", "MIUIX_DEFAULT", "OCEAN_BLUE", "COBALT_DEFAULT" -> COBALT_DEFAULT
            "MONET_DYNAMIC" -> MONET_DYNAMIC
            else -> runCatching { valueOf(raw) }.getOrDefault(COBALT_DEFAULT)
        }
    }
}

data class AppAppearanceConfig(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val palette: AppColorPalette = AppColorPalette.COBALT_DEFAULT,
)

@Immutable
data class KinoColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceCard: Color,
    val surfaceSubtle: Color,
    val surfaceTrack: Color,
    val primary: Color,
    val primaryDeep: Color,
    val primarySoft: Color,
    val onPrimary: Color,
    val shield: Color,
    val shieldSoft: Color,
    val mediaAccent: Color,
    val mediaAccentSoft: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val borderHairline: Color,
    val divider: Color,
    val warning: Color,
    val warningSoft: Color,
    val error: Color,
    val errorSoft: Color,
)

object KinoCinemaColors {
    val Canvas = Color(0xFF090A0D)
    val Surface = Color(0xFF151820)
    val HudGlassDark = Color(0x990B0D12)
    val HudBorder = Color(0x1EFFFFFF)
    val Accent = Color(0xFF246BFD)
    val BufferTrack = Color(0x80FFFFFF)
}

private fun contrastOnAccent(accent: Color): Color {
    val lum = accent.luminance()
    val contrastWhite = 1.05f / (lum + 0.05f)
    val contrastDark = (lum + 0.05f) / 0.055f
    return if (contrastWhite >= 4.5f || contrastWhite >= contrastDark) Color.White else Color(0xFF111318)
}

private fun darkenForLightText(accent: Color): Color {
    if (accent == Color(0xFF246BFD)) return Color(0xFF0052D6)
    val darkTarget = Color(0xFF0A0D14)
    var t = 0f
    while (t <= 0.72f) {
        val inv = 1f - t
        val candidate = Color(
            red = accent.red * inv + darkTarget.red * t,
            green = accent.green * inv + darkTarget.green * t,
            blue = accent.blue * inv + darkTarget.blue * t,
            alpha = 1f,
        )
        val contrastOnWhite = 1.05f / (candidate.luminance() + 0.05f)
        if (contrastOnWhite >= 4.5f) return candidate
        t += 0.08f
    }
    return Color(
        red = accent.red * 0.28f + darkTarget.red * 0.72f,
        green = accent.green * 0.28f + darkTarget.green * 0.72f,
        blue = accent.blue * 0.28f + darkTarget.blue * 0.72f,
        alpha = 1f,
    )
}

private fun lightKinoColors(accent: Color): KinoColors = KinoColors(
    isDark = false,
    background = Color(0xFFF8F9FB),
    surface = Color(0xFFF5F6F8),
    surfaceCard = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFF3F4F6),
    surfaceTrack = Color(0xFFEDEEF0),
    primary = accent,
    primaryDeep = darkenForLightText(accent),
    primarySoft = accent.copy(alpha = 0.12f),
    onPrimary = contrastOnAccent(accent),
    shield = Color(0xFF006D43),
    shieldSoft = Color(0x1F16A369),
    mediaAccent = Color(0xFF0284C7),
    mediaAccentSoft = Color(0x1F0EA5E9),
    textPrimary = Color(0xFF191C1E),
    textSecondary = Color(0xFF424655),
    textMuted = Color(0xFF626576),
    borderHairline = Color(0x140F172A),
    divider = Color(0x140F172A),
    warning = Color(0xFFD97706),
    warningSoft = Color(0xFFFEF3C7),
    error = Color(0xFFBA1A1A),
    errorSoft = Color(0x1ABA1A1A),
)

internal fun darkKinoColors(accent: Color): KinoColors = KinoColors(
    isDark = true,
    background = Color(0xFF0E1116),
    surface = Color(0xFF0E1116),
    surfaceCard = Color(0xFF171B22),
    surfaceSubtle = Color(0xFF1E242E),
    surfaceTrack = Color(0xFF272F3B),
    primary = accent,
    primaryDeep = accent,
    primarySoft = accent.copy(alpha = 0.20f),
    onPrimary = contrastOnAccent(accent),
    shield = Color(0xFF34C77B),
    shieldSoft = Color(0x2634C77B),
    mediaAccent = Color(0xFF38BDF8),
    mediaAccentSoft = Color(0x2638BDF8),
    textPrimary = Color(0xFFF1F3F6),
    textSecondary = Color(0xFF9AA3B2),
    textMuted = Color(0xFF8B95A5),
    borderHairline = Color(0x1FFFFFFF),
    divider = Color(0x16FFFFFF),
    warning = Color(0xFFF59E0B),
    warningSoft = Color(0x29F59E0B),
    error = Color(0xFFFF6B6B),
    errorSoft = Color(0x26FF6B6B),
)

val LocalKinoColors = staticCompositionLocalOf { lightKinoColors(Color(0xFF246BFD)) }

object KinoTheme {
    val colors: KinoColors
        @Composable get() = LocalKinoColors.current
}

val KinoTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 23.sp,
        letterSpacing = (-0.15).sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 14.sp,
    ),
)

@Composable
fun isAppDarkTheme(mode: AppThemeMode): Boolean = when (mode) {
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK -> true
}

@Composable
fun KinoAppTheme(
    appearance: AppAppearanceConfig,
    forceDarkSystemBars: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val darkTheme = isAppDarkTheme(appearance.themeMode)
    val useDynamic = appearance.palette == AppColorPalette.MONET_DYNAMIC &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val m3Scheme = remember(darkTheme, useDynamic, appearance.palette, context) {
        when {
            useDynamic && darkTheme -> dynamicDarkColorScheme(context)
            useDynamic && !darkTheme -> dynamicLightColorScheme(context)
            darkTheme -> {
                val accent = appearance.palette.seedColor?.let {
                    if (it == Color(0xFF246BFD)) Color(0xFF3B82FF) else it
                } ?: Color(0xFF3B82FF)
                darkColorScheme(
                    primary = accent,
                    onPrimary = contrastOnAccent(accent),
                    background = Color(0xFF0E1116),
                    surface = Color(0xFF171B22),
                    surfaceVariant = Color(0xFF1E242E),
                    onBackground = Color(0xFFF1F3F6),
                    onSurface = Color(0xFFF1F3F6),
                    onSurfaceVariant = Color(0xFF9AA3B2),
                    error = Color(0xFFFF6B6B),
                )
            }
            else -> {
                val accent = appearance.palette.seedColor ?: Color(0xFF246BFD)
                lightColorScheme(
                    primary = accent,
                    onPrimary = contrastOnAccent(accent),
                    background = Color(0xFFF8F9FB),
                    surface = Color(0xFFFFFFFF),
                    surfaceVariant = Color(0xFFF3F4F6),
                    onBackground = Color(0xFF191C1E),
                    onSurface = Color(0xFF191C1E),
                    onSurfaceVariant = Color(0xFF424655),
                    error = Color(0xFFBA1A1A),
                )
            }
        }
    }

    val resolvedAccent = if (useDynamic) {
        m3Scheme.primary
    } else if (darkTheme && appearance.palette == AppColorPalette.COBALT_DEFAULT) {
        Color(0xFF3B82FF)
    } else {
        appearance.palette.seedColor ?: Color(0xFF246BFD)
    }

    val kinoColors = remember(darkTheme, resolvedAccent) {
        if (darkTheme) darkKinoColors(resolvedAccent) else lightKinoColors(resolvedAccent)
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        LaunchedEffect(darkTheme, forceDarkSystemBars) {
            val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            val useLightIcons = darkTheme || forceDarkSystemBars
            insetsController.isAppearanceLightStatusBars = !useLightIcons
            insetsController.isAppearanceLightNavigationBars = !useLightIcons
        }
    }

    CompositionLocalProvider(LocalKinoColors provides kinoColors) {
        MaterialTheme(
            colorScheme = m3Scheme,
            typography = KinoTypography,
            content = content,
        )
    }
}
