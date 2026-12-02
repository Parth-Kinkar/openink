package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import io.github.parthkinkar.openink.settings.ThemeMode

/** True when the app UI is dark. The paper stays white either way (document dark mode is separate). */
val LocalDarkUi = staticCompositionLocalOf { false }

private val Brand = Color(0xFF3B5BDB)
private val BrandLight = Color(0xFFB4C3FF)

private val LightColors = lightColorScheme(
    primary = Brand,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE3FF),
    secondaryContainer = Color(0xFFE2E4F2),
)

private val DarkColors = darkColorScheme(
    primary = BrandLight,
    onPrimary = Color(0xFF0F2366),
    primaryContainer = Color(0xFF263C8F),
    secondaryContainer = Color(0xFF3A3D4B),
    background = Color(0xFF121316),
    surface = Color(0xFF1A1B1F),
    surfaceContainerLow = Color(0xFF16171A),
    surfaceContainer = Color(0xFF1E1F23),
    surfaceContainerHigh = Color(0xFF26272C),
)

@Composable
fun isDarkUi(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun OpeninkTheme(dark: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDarkUi provides dark) {
        MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
    }
}
