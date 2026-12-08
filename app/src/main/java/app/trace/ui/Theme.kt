package app.trace.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.trace.AppTheme
import app.trace.ThemeMode

private val TraceAccent = Color(0xFF6E56CF)

/** The accent everywhere in the app: the current theme's primary colour (Trace purple, wallpaper, or yours). */
val Accent: Color
    @Composable @androidx.compose.runtime.ReadOnlyComposable get() = MaterialTheme.colorScheme.primary

/** Colours for the pill tabs: Trace's off-white pill, or Material You's container colours. */
data class PillColors(val pill: Color, val onPill: Color, val idle: Color, val bar: Color)
val LocalPillColors = staticCompositionLocalOf { PillColors(Color(0xFFF2F2F2), Color.Black, Color(0xFF8A8A8E), Color.Black) }

private val TraceDark = darkColorScheme(
    primary = TraceAccent, secondary = TraceAccent, background = Color.Black, surface = Color.Black,
    surfaceVariant = Color(0xFF1A1A1E), surfaceContainer = Color(0xFF121214), surfaceContainerHigh = Color(0xFF1A1A1E),
    onBackground = Color(0xFFF2F2F2), onSurface = Color(0xFFF2F2F2), onSurfaceVariant = Color(0xFFB4B4BA),
    outline = Color(0xFF3A3A40), outlineVariant = Color(0xFF2A2A30),
)
private val TraceLight = lightColorScheme(
    primary = TraceAccent, secondary = TraceAccent, background = Color(0xFFFAF8F3), surface = Color(0xFFFAF8F3),
    surfaceVariant = Color(0xFFEFEBE3), surfaceContainer = Color(0xFFF3F0E9), surfaceContainerHigh = Color(0xFFEDE9E1),
    onBackground = Color(0xFF151518), onSurface = Color(0xFF151518), outline = Color(0xFFCFC8BA),
)

@Composable
fun TraceTheme(theme: AppTheme, mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    val ctx = LocalContext.current
    val scheme: ColorScheme = when {
        theme == AppTheme.MATERIAL_YOU && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        theme == AppTheme.CUSTOM -> Palette.composeScheme(app.trace.Settings.accentSeed(ctx), dark)
        dark -> TraceDark
        else -> TraceLight
    }.let { if (dark && theme != AppTheme.TRACE && app.trace.Settings.pureBlack(ctx)) pureBlack(it) else it }
    val pills = if (theme == AppTheme.MATERIAL_YOU || theme == AppTheme.CUSTOM) {
        PillColors(scheme.secondaryContainer, scheme.onSecondaryContainer, scheme.onSurfaceVariant, scheme.surfaceContainer)
    } else if (dark) {
        PillColors(Color(0xFFF2F2F2), Color.Black, Color(0xFF8A8A8E), Color.Black)
    } else {
        PillColors(Color(0xFF151518), Color(0xFFF2F2F2), Color(0xFF8A8A8E), Color(0xFFFAF8F3))
    }
    CompositionLocalProvider(LocalPillColors provides pills) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/**
 * OLED black for Material You and Custom: background and surfaces #000000, containers near-black with a faint tint of
 * the theme colour (so cards and the pill bar still separate). Accent and container colours stay.
 */
fun pureBlack(s: ColorScheme): ColorScheme {
    fun near(grey: Int, tint: Float): Color =
        androidx.compose.ui.graphics.lerp(Color(grey, grey, grey), s.primary.copy(alpha = 1f).let { Color(it.red * 0.35f, it.green * 0.35f, it.blue * 0.35f) }, tint)
    return s.copy(
        background = Color.Black, surface = Color.Black, surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black, surfaceContainerLow = near(0x0A, 0.10f), surfaceContainer = near(0x10, 0.14f),
        surfaceContainerHigh = near(0x16, 0.16f), surfaceContainerHighest = near(0x1C, 0.18f), surfaceVariant = near(0x1C, 0.18f),
        surfaceBright = near(0x24, 0.18f),
    )
}
