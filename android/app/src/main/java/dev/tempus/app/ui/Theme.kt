package dev.tempus.app.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.tempus.app.AppPrefs
import dev.tempus.app.R

// "Projection" (docs/DESIGN.md): warm near-black, marquee gold, frame title cards.

private val Dark = darkColorScheme(
    background = Color(0xFF11100E),
    surface = Color(0xFF171512),
    surfaceContainerLowest = Color(0xFF0C0B0A),
    surfaceContainerLow = Color(0xFF1C1A16),
    surfaceContainer = Color(0xFF221F1A),
    surfaceContainerHigh = Color(0xFF2B2721),
    surfaceContainerHighest = Color(0xFF35302A),
    surfaceVariant = Color(0xFF2B2721),
    onBackground = Color(0xFFEEE7DA),
    onSurface = Color(0xFFEEE7DA),
    onSurfaceVariant = Color(0xFFB3AA9A),
    outline = Color(0xFF6E665A),
    outlineVariant = Color(0xFF3F3A33),
    primary = Color(0xFFE9B949),
    onPrimary = Color(0xFF241A00),
    primaryContainer = Color(0xFF4A3A10),
    onPrimaryContainer = Color(0xFFF8DE9A),
    secondary = Color(0xFFE86A5A),
    onSecondary = Color(0xFF2A0805),
    secondaryContainer = Color(0xFF4A3A10),
    onSecondaryContainer = Color(0xFFF8DE9A),
    tertiary = Color(0xFF7FC7C0),
    onTertiary = Color(0xFF00201E),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color(0xFF000000),
)

private val Light = lightColorScheme(
    background = Color(0xFFF6F1E7),
    surface = Color(0xFFFBF7EF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4EEE3),
    surfaceContainer = Color(0xFFEFE8DB),
    surfaceContainerHigh = Color(0xFFE8E0D1),
    surfaceContainerHighest = Color(0xFFE1D8C7),
    surfaceVariant = Color(0xFFE8E0D1),
    onBackground = Color(0xFF1C1915),
    onSurface = Color(0xFF1C1915),
    onSurfaceVariant = Color(0xFF4D463C),
    outline = Color(0xFF7C7366),
    outlineVariant = Color(0xFFD6CDBD),
    primary = Color(0xFF7A5600),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDF9C),
    onPrimaryContainer = Color(0xFF261A00),
    secondary = Color(0xFFA3352A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFDF9C),
    onSecondaryContainer = Color(0xFF261A00),
    tertiary = Color(0xFF1F6A64),
    onTertiary = Color(0xFFFFFFFF),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    scrim = Color(0xFF000000),
)

private fun atkinson(weight: Int) =
    Font(R.font.atkinson_next, weight = FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

val Serif = FontFamily(
    Font(R.font.instrument_serif, FontWeight.Normal),
    Font(R.font.instrument_serif_italic, FontWeight.Normal, FontStyle.Italic),
)
val Sans = FontFamily(atkinson(400), atkinson(500), atkinson(600), atkinson(700))
val Mono = FontFamily(Font(R.font.plex_mono, FontWeight.Normal), Font(R.font.plex_mono_medium, FontWeight.Medium))

private val Type = Typography(
    displaySmall = TextStyle(fontFamily = Serif, fontSize = 36.sp, lineHeight = 40.sp),
    headlineMedium = TextStyle(fontFamily = Serif, fontSize = 30.sp, lineHeight = 34.sp),
    headlineSmall = TextStyle(fontFamily = Serif, fontSize = 26.sp, lineHeight = 30.sp, letterSpacing = 0.04.em),
    titleLarge = TextStyle(fontFamily = Serif, fontSize = 28.sp, lineHeight = 32.sp),
    titleMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = Sans, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = Sans, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = Sans, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp),
)

/** Changing numbers are always mono, so live timecodes don't jitter. */
object TempusType {
    val timecode = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp)
    val timecodeLarge = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 18.sp, lineHeight = 24.sp)
    val label = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp)
    val log = TextStyle(fontFamily = Mono, fontSize = 12.sp, lineHeight = 18.sp)
}

private val ShapeSet = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(4.dp), // buttons, chips, fields
    medium = RoundedCornerShape(6.dp), // cards, containers
    large = RoundedCornerShape(6.dp),
    extraLarge = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp), // sheets, dialogs
)

@Immutable
data class Extras(val look: AppPrefs.Look, val dark: Boolean, val tiles: List<Color>)

val LocalExtras = staticCompositionLocalOf { Extras(AppPrefs.Look.CINEMATIC, true, emptyList()) }

private val TilesDark = listOf(0xFF2A1F1D, 0xFF2A2618, 0xFF182826, 0xFF1E2126, 0xFF22241A, 0xFF261E22).map(::Color)
private val TilesLight = listOf(0xFFEADBD7, 0xFFE9E3CC, 0xFFD3E6E3, 0xFFDDE1E8, 0xFFE2E5D3, 0xFFE8DCE2).map(::Color)

@Composable
fun TempusTheme(look: AppPrefs.Look, wallpaper: Boolean, mode: AppPrefs.ThemeMode = AppPrefs.ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) {
        AppPrefs.ThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppPrefs.ThemeMode.LIGHT -> false
        AppPrefs.ThemeMode.DARK -> true
    }
    var scheme: ColorScheme = if (dark) Dark else Light
    if (wallpaper && Build.VERSION.SDK_INT >= 31) {
        // Only the accent families follow the wallpaper; surfaces stay ours.
        val dyn = if (dark) dynamicDarkColorScheme(LocalContext.current) else dynamicLightColorScheme(LocalContext.current)
        scheme = scheme.copy(
            primary = dyn.primary, onPrimary = dyn.onPrimary, primaryContainer = dyn.primaryContainer, onPrimaryContainer = dyn.onPrimaryContainer,
            secondary = dyn.secondary, onSecondary = dyn.onSecondary, tertiary = dyn.tertiary, onTertiary = dyn.onTertiary,
        )
    }
    if (look == AppPrefs.Look.CALM) scheme = scheme.copy(background = scheme.surfaceContainerLow)
    CompositionLocalProvider(LocalExtras provides Extras(look, dark, if (dark) TilesDark else TilesLight)) {
        MaterialTheme(colorScheme = scheme, typography = Type, shapes = ShapeSet, content = content)
    }
}
