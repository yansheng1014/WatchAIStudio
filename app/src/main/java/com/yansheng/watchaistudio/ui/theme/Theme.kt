package com.yansheng.watchaistudio.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme

/**
 * WatchAIStudio 原生 Wear OS Material 3 配色方案。
 * 纯黑 OLED 背景 + Gemini 星辉蓝主色 + 极光翡翠绿运行态 + 柔和琥珀警告 + 温润珊瑚红超限/异常。
 */
val WatchAiStudioColorScheme = ColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF1A3A68),
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondary = Color(0xFF5BE49B),
    onSecondary = Color(0xFF00381F),
    secondaryContainer = Color(0xFF0E472D),
    onSecondaryContainer = Color(0xFFA8F5C8),
    tertiary = Color(0xFFFFCF6E),
    onTertiary = Color(0xFF3E2D00),
    tertiaryContainer = Color(0xFF4B3700),
    onTertiaryContainer = Color(0xFFFFE5A6),
    background = Color.Black,
    onBackground = Color(0xFFF1F5F9),
    surfaceContainerLow = Color(0xFF12151C),
    surfaceContainer = Color(0xFF191E28),
    surfaceContainerHigh = Color(0xFF232A38),
    onSurface = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF334155),
    outlineVariant = Color(0xFF1E293B),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5A1D1E),
    onErrorContainer = Color(0xFFFFDAD6)
)

@Composable
fun WatchAiStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WatchAiStudioColorScheme,
        content = content
    )
}
