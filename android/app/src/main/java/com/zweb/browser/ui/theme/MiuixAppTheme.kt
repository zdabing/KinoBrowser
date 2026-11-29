package com.zweb.browser.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

enum class AppThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
}

enum class AppColorPalette(val label: String, val seedColor: Color?) {
    MIUIX_DEFAULT("HyperOS 默认", null),
    MONET_DYNAMIC("系统动态取色", null),
    OCEAN_BLUE("海蓝", Color(0xFF3482FF)),
    EMERALD("翠绿", Color(0xFF1E9E63)),
    VIOLET("紫罗兰", Color(0xFF7B61FF)),
    AMBER("琥珀", Color(0xFFE68A00)),
    CRIMSON("绯红", Color(0xFFE53950)),
}

data class AppAppearanceConfig(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val palette: AppColorPalette = AppColorPalette.MIUIX_DEFAULT,
)

@Composable
fun isAppDarkTheme(mode: AppThemeMode): Boolean = when (mode) {
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK -> true
}

@Composable
fun miuixSuccessColor(): Color {
    val bg = MiuixTheme.colorScheme.surface
    val luminance = 0.299f * bg.red + 0.587f * bg.green + 0.114f * bg.blue
    return if (luminance < 0.5f) Color(0xFF34C77B) else Color(0xFF1F9D55)
}

@Composable
fun ZBrowserMiuixTheme(
    appearance: AppAppearanceConfig,
    content: @Composable () -> Unit,
) {
    val mode = when (appearance.palette) {
        AppColorPalette.MIUIX_DEFAULT -> when (appearance.themeMode) {
            AppThemeMode.SYSTEM -> ColorSchemeMode.System
            AppThemeMode.LIGHT -> ColorSchemeMode.Light
            AppThemeMode.DARK -> ColorSchemeMode.Dark
        }
        else -> when (appearance.themeMode) {
            AppThemeMode.SYSTEM -> ColorSchemeMode.MonetSystem
            AppThemeMode.LIGHT -> ColorSchemeMode.MonetLight
            AppThemeMode.DARK -> ColorSchemeMode.MonetDark
        }
    }
    val keyColor = appearance.palette.seedColor

    val controller = remember {
        ThemeController(
            colorSchemeMode = mode,
            keyColor = keyColor,
        )
    }
    SideEffect {
        controller.colorSchemeMode = mode
        controller.keyColor = keyColor
    }

    MiuixTheme(
        controller = controller,
        content = content,
    )
}
