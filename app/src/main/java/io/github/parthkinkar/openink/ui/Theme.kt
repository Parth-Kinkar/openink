package io.github.parthkinkar.openink.ui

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
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.parthkinkar.openink.R
import io.github.parthkinkar.openink.settings.ThemeMode

/** True when the app UI is dark. The paper stays white either way (document dark mode is separate). */
val LocalDarkUi = staticCompositionLocalOf { false }

/**
 * The 2.0 colour tokens (FigCraft collection "Theme", modes Dark / Light; CLAUDE.md →
 * "UI redesign 2.0"). New UI reads these through [Oi.colors] instead of raw colours.
 */
@Immutable
data class OiColors(
    val bg: Color,
    val sidebar: Color,
    val card: Color,
    val field: Color,
    val desk: Color,
    val outline: Color,
    val text: Color,
    val textMuted: Color,
    val textFaint: Color,
    val primary: Color,
    val onPrimary: Color,
    val primarySoft: Color,
    val onPrimarySoft: Color,
    val danger: Color,
    val scrim: Color,
)

private val DarkOi = OiColors(
    bg = Color(0xFF101114), sidebar = Color(0xFF16171B), card = Color(0xFF1C1D22), field = Color(0xFF24252C),
    desk = Color(0xFF26272E), outline = Color(0xFF2D2F37),
    text = Color(0xFFEDEEF3), textMuted = Color(0xFF9C9FAD), textFaint = Color(0xFF6C6F7C),
    primary = Color(0xFF8FA3FF), onPrimary = Color(0xFF0D1850), primarySoft = Color(0xFF262F5E), onPrimarySoft = Color(0xFFD9DFFF),
    danger = Color(0xFFFF8A80), scrim = Color(0xA0000000),
)

/** Settings → Pure black: the dark theme on true black (OLED screens switch those pixels off). */
private val BlackOi = DarkOi.copy(
    bg = Color.Black, sidebar = Color.Black, card = Color(0xFF0B0B0D), field = Color(0xFF1A1B1F),
    desk = Color(0xFF17181C), outline = Color(0xFF2A2C33), primarySoft = Color(0xFF1D2550),
)

private val LightOi = OiColors(
    bg = Color(0xFFF3F4F8), sidebar = Color(0xFFFFFFFF), card = Color(0xFFFFFFFF), field = Color(0xFFE9EBF1),
    desk = Color(0xFFE7E9F0), outline = Color(0xFFDCDFE7),
    text = Color(0xFF14151A), textMuted = Color(0xFF5C606E), textFaint = Color(0xFF8B8F9C),
    primary = Color(0xFF3B5BDB), onPrimary = Color.White, primarySoft = Color(0xFFE1E6FF), onPrimarySoft = Color(0xFF1D2E85),
    danger = Color(0xFFC62828), scrim = Color(0x5514151A),
)

val LocalOi = staticCompositionLocalOf { DarkOi }

/** Fixed accent colours (not themed): the folder colour presets, the star, tag dots. */
object OiAccent {
    val Star = Color(0xFFFFC53D)
    val DeleteRed = Color(0xFFE5484D)
    val SyncGreen = Color(0xFF3DD68C)
}

@OptIn(ExperimentalTextApi::class)
private fun inter(weight: Int, display: Boolean) = Font(
    R.font.inter_variable,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight),
        FontVariation.Setting("opsz", if (display) 32f else 14f),
    ),
)

/** Inter for everything in the UI. */
val InterFamily = FontFamily(listOf(400, 500, 600, 700).map { inter(it, display = false) })

/** Inter's display cut (optical size 32): screen and section titles. */
val InterDisplayFamily = FontFamily(listOf(500, 600, 700).map { inter(it, display = true) })

@OptIn(ExperimentalTextApi::class)
private fun symbols(fill: Float) = FontFamily(
    Font(R.font.material_symbols_rounded, variationSettings = FontVariation.Settings(FontVariation.Setting("FILL", fill))),
)

/** Material Symbols Rounded, outline and filled. Drawn with [SymIcon]. */
val SymbolsOutline = symbols(0f)
val SymbolsFilled = symbols(1f)

/** The 2.0 text styles (sizes in sp = the design's dp at the default font scale). */
object OiType {
    val ScreenTitle = TextStyle(fontFamily = InterDisplayFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, letterSpacing = (-0.01).em)
    val DialogTitle = TextStyle(fontFamily = InterDisplayFamily, fontWeight = FontWeight.SemiBold, fontSize = 22.sp)
    val Section = TextStyle(fontFamily = InterDisplayFamily, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
    val Brand = TextStyle(fontFamily = InterDisplayFamily, fontWeight = FontWeight.Bold, fontSize = 21.sp, letterSpacing = (-0.01).em)
    val Label = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 15.sp)
    val LabelStrong = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    val Body = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 14.5.sp)
    val Button = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
    val CardTitle = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
    val Meta = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 12.5.sp)
    val Count = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp)
    val Caps = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 0.08.em)
}

/** Shortcut: `Oi.colors.text`. */
object Oi {
    val colors: OiColors @Composable get() = LocalOi.current
}

private fun scheme(dark: Boolean, c: OiColors) = if (dark) darkColorScheme(
    primary = c.primary, onPrimary = c.onPrimary,
    primaryContainer = c.primarySoft, onPrimaryContainer = c.onPrimarySoft,
    secondaryContainer = Color(0xFF3A3D4B),
    background = c.bg, onBackground = c.text,
    surface = c.card, onSurface = c.text, onSurfaceVariant = c.textMuted,
    surfaceContainerLowest = c.bg, surfaceContainerLow = c.sidebar, surfaceContainer = c.card,
    surfaceContainerHigh = c.field, surfaceContainerHighest = c.field,
    outline = c.textFaint, outlineVariant = c.outline, error = c.danger,
) else lightColorScheme(
    primary = c.primary, onPrimary = c.onPrimary,
    primaryContainer = c.primarySoft, onPrimaryContainer = c.onPrimarySoft,
    secondaryContainer = Color(0xFFE2E4F2),
    // Neutral surfaces from our tokens (Material's defaults are lavender-tinted): the editor's desk, bars and menus.
    background = c.bg, onBackground = c.text,
    surface = c.card, onSurface = c.text, onSurfaceVariant = c.textMuted, surfaceVariant = c.field,
    surfaceContainerLowest = c.card, surfaceContainerLow = c.bg, surfaceContainer = c.card,
    surfaceContainerHigh = c.field, surfaceContainerHighest = Color(0xFFE1E4EB),
    outline = c.textFaint, outlineVariant = c.outline,
    error = c.danger,
)

/** Material's text styles in Inter, so older screens match the new font too. */
private val AppTypography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = InterDisplayFamily),
        displayMedium = displayMedium.copy(fontFamily = InterDisplayFamily),
        displaySmall = displaySmall.copy(fontFamily = InterDisplayFamily),
        headlineLarge = headlineLarge.copy(fontFamily = InterDisplayFamily),
        headlineMedium = headlineMedium.copy(fontFamily = InterDisplayFamily),
        headlineSmall = headlineSmall.copy(fontFamily = InterDisplayFamily),
        titleLarge = titleLarge.copy(fontFamily = InterFamily),
        titleMedium = titleMedium.copy(fontFamily = InterFamily),
        titleSmall = titleSmall.copy(fontFamily = InterFamily),
        bodyLarge = bodyLarge.copy(fontFamily = InterFamily),
        bodyMedium = bodyMedium.copy(fontFamily = InterFamily),
        bodySmall = bodySmall.copy(fontFamily = InterFamily),
        labelLarge = labelLarge.copy(fontFamily = InterFamily),
        labelMedium = labelMedium.copy(fontFamily = InterFamily),
        labelSmall = labelSmall.copy(fontFamily = InterFamily),
    )
}

@Composable
fun isDarkUi(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun OpeninkTheme(dark: Boolean, black: Boolean = false, content: @Composable () -> Unit) {
    val colors = if (!dark) LightOi else if (black) BlackOi else DarkOi
    CompositionLocalProvider(LocalDarkUi provides dark, LocalOi provides colors) {
        MaterialTheme(colorScheme = scheme(dark, colors), typography = AppTypography, content = content)
    }
}
