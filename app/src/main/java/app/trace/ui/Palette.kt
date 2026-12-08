package app.trace.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import app.trace.AppTheme
import app.trace.Settings
import com.materialkolor.dynamiccolor.DynamicColor
import com.materialkolor.dynamiccolor.DynamicScheme
import com.materialkolor.dynamiccolor.MaterialDynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.scheme.SchemeTonalSpot
import com.materialkolor.score.Score

/**
 * Trace's colours. A picked colour is only a seed: the whole palette (buttons, containers, lightly
 * tinted surfaces, outlines, light and dark) is generated from it with Material Color Utilities, the
 * same method Material You uses for wallpaper colours, so it never looks out of place and text keeps
 * its contrast.
 */
object Palette {
    const val TRACE: Int = 0xFF6E56CF.toInt()

    /** Hand-checked seeds for the preset row. */
    val presets: List<Pair<String, Int>> = listOf(
        "Trace" to TRACE, "Ink" to 0xFF2F5DA8.toInt(), "Teal" to 0xFF0F8A84.toInt(), "Moss" to 0xFF4F7A3A.toInt(),
        "Amber" to 0xFFC98A12.toInt(), "Terracotta" to 0xFFC0603F.toInt(), "Rose" to 0xFFC2456B.toInt(),
        "Plum" to 0xFF8A3F8C.toInt(), "Slate" to 0xFF56657A.toInt(), "Graphite" to 0xFF4A4A50.toInt(),
    )

    private val colors = MaterialDynamicColors()

    fun scheme(seed: Int, dark: Boolean): DynamicScheme = SchemeTonalSpot(Hct.fromInt(seed), dark, 0.0)

    private fun DynamicColor.argb(s: DynamicScheme) = getArgb(s)

    /** Compose colour scheme generated from [seed]. */
    fun composeScheme(seed: Int, dark: Boolean): ColorScheme {
        val s = scheme(seed, dark)
        fun c(d: DynamicColor) = Color(d.argb(s))
        val base = if (dark) darkColorScheme() else lightColorScheme()
        return base.copy(
            primary = c(colors.primary), onPrimary = c(colors.onPrimary),
            primaryContainer = c(colors.primaryContainer), onPrimaryContainer = c(colors.onPrimaryContainer),
            secondary = c(colors.secondary), onSecondary = c(colors.onSecondary),
            secondaryContainer = c(colors.secondaryContainer), onSecondaryContainer = c(colors.onSecondaryContainer),
            tertiary = c(colors.tertiary), onTertiary = c(colors.onTertiary),
            tertiaryContainer = c(colors.tertiaryContainer), onTertiaryContainer = c(colors.onTertiaryContainer),
            background = c(colors.background), onBackground = c(colors.onBackground),
            surface = c(colors.surface), onSurface = c(colors.onSurface),
            surfaceVariant = c(colors.surfaceVariant), onSurfaceVariant = c(colors.onSurfaceVariant),
            surfaceContainerLowest = c(colors.surfaceContainerLowest), surfaceContainerLow = c(colors.surfaceContainerLow),
            surfaceContainer = c(colors.surfaceContainer), surfaceContainerHigh = c(colors.surfaceContainerHigh),
            surfaceContainerHighest = c(colors.surfaceContainerHighest),
            outline = c(colors.outline), outlineVariant = c(colors.outlineVariant),
            inverseSurface = c(colors.inverseSurface), inverseOnSurface = c(colors.inverseOnSurface),
            inversePrimary = c(colors.inversePrimary), surfaceTint = c(colors.primary),
            error = c(colors.error), onError = c(colors.onError),
        )
    }

    /** The seed Trace is using now (null = Trace's built-in look; Material You uses the wallpaper). */
    fun seed(c: Context): Int? = when (Settings.theme(c)) {
        AppTheme.TRACE -> null
        AppTheme.MATERIAL_YOU -> if (Build.VERSION.SDK_INT >= 31) c.getColor(android.R.color.system_accent1_500) else null
        AppTheme.CUSTOM -> Settings.accentSeed(c)
    }

    /**
     * A strong colour with white text on it (tone 40 of the seed's primary tones), for the bubble, the
     * learn chip and the Fix panel's buttons. White on tone 40 always meets 4.5:1.
     */
    fun accentArgb(c: Context): Int = seed(c)?.let { tone(it, 40) } ?: TRACE

    private val toneCache = HashMap<Long, Int>()

    /** Cached: the bubble asks on every screen change, and building a scheme isn't free. */
    fun tone(seed: Int, tone: Int): Int = synchronized(toneCache) {
        toneCache.getOrPut((seed.toLong() shl 8) or tone.toLong()) { scheme(seed, dark = false).primaryPalette.tone(tone) }
    }

    /** True when the shown colour had to move away from the picked one to keep text readable. */
    fun adjusted(seed: Int): Boolean {
        val picked = Hct.fromInt(seed); val shown = Hct.fromInt(tone(seed, 40))
        return kotlin.math.abs(picked.tone - shown.tone) > 18 || picked.chroma - shown.chroma > 30
    }

    // ---- Bubble colour

    /** The bubble's background for the app in front, or null for the default dark bubble. */
    fun bubbleArgb(c: Context, foregroundPkg: String?): Int? = when (Settings.bubbleColor(c)) {
        app.trace.BubbleColor.DEFAULT -> null
        app.trace.BubbleColor.TRACE -> accentArgb(c)
        app.trace.BubbleColor.MATERIAL_YOU -> if (Build.VERSION.SDK_INT >= 31) tone(c.getColor(android.R.color.system_accent1_500), 40) else null
        app.trace.BubbleColor.PICK -> tone(Settings.bubbleSeed(c), 40)
        app.trace.BubbleColor.MATCH_APP -> foregroundPkg?.let { appTint(c, it).argb }
    }

    /** Where a "Match the app" colour came from (shown in Settings → Bubble). */
    enum class TintSource(val label: String) { YOURS("your colour"), BRAND("brand colour"), THEME("app's theme colour"), ICON("icon colour"), NONE("default") }

    /** [argb]: the bubble colour (null = default dark bubble). [contrast]: black/white brand, so the bubble contrasts. */
    data class AppTint(val argb: Int?, val source: TintSource, val contrast: Boolean = false)

    private val themeCache = HashMap<String, Int?>()
    private val iconCache = HashMap<String, Int?>()

    /**
     * "Match the app", in order: your per-app colour > the built-in brand colour (pinned ones always) > the app's
     * declared theme colour > its icon's main colour. Black-and-white brands contrast with the screen instead: a
     * near-white bubble in dark mode, near-black in light mode. Nothing on screen is read; icons and themes are cached.
     */
    fun appTint(c: Context, pkg: String): AppTint {
        Settings.appColorOverride(c, pkg)?.let { return AppTint(it, TintSource.YOURS) }
        val brand = BrandTable.entries[pkg]
        if (brand != null && (brand.mono || isMono(brand.rgb))) return AppTint(contrastFor(c), TintSource.BRAND, contrast = true)
        if (brand != null) return AppTint(0xFF000000.toInt() or brand.rgb, TintSource.BRAND)
        themeColor(c, pkg)?.let { return AppTint(it, TintSource.THEME) }
        iconColor(c, pkg)?.let { return AppTint(it, TintSource.ICON) }
        return AppTint(null, TintSource.NONE)
    }

    /** Colour for black-and-white brands: the opposite of the (probably) dark or light app behind the bubble. */
    fun contrastFor(c: Context): Int {
        val night = (c.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        return if (night) 0xFFF2F2F2.toInt() else 0xFF111111.toInt()
    }

    /** Very low colourfulness: a black, white or grey brand. */
    fun isMono(rgb: Int): Boolean = Hct.fromInt(0xFF000000.toInt() or rgb).chroma < 12

    /** Framework / Material defaults that say nothing about the app. */
    private val genericThemeColours = setOf(0x6200EE, 0x3700B3, 0x6750A4, 0x6650A4, 0x625B71, 0xD0BCFF, 0x008577, 0x00574B,
        0x3F51B5, 0x303F9F, 0xFF4081, 0x009688, 0x2196F3, 0x03DAC5, 0x018786)

    /** The app's declared theme colour (colorPrimary / colorAccent from its manifest theme), or null. */
    fun themeColor(c: Context, pkg: String): Int? = synchronized(themeCache) {
        themeCache.getOrPut(pkg) {
            runCatching {
                val info = c.packageManager.getApplicationInfo(pkg, 0)
                if (info.theme == 0) return@runCatching null
                val pc = c.createPackageContext(pkg, 0)
                pc.setTheme(info.theme)
                val a = pc.theme.obtainStyledAttributes(intArrayOf(android.R.attr.colorPrimary, android.R.attr.colorAccent))
                val found = listOf(a.getColor(0, 0), a.getColor(1, 0)); a.recycle()
                found.firstOrNull { col -> (col ushr 24) == 0xFF && (col and 0xFFFFFF) !in genericThemeColours && !isMono(col) &&
                    // the system accent (dynamic colour) isn't the app's own colour
                    !(Build.VERSION.SDK_INT >= 31 && col == c.getColor(android.R.color.system_accent1_600)) }
            }.getOrNull()
        }
    }

    /** The icon's most common colourful colour, exactly (not darkened), or null for grey/black/white icons. */
    fun iconColor(c: Context, pkg: String): Int? = synchronized(iconCache) {
        iconCache.getOrPut(pkg) {
            runCatching {
                val icon = c.packageManager.getApplicationIcon(pkg)
                val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                icon.setBounds(0, 0, 64, 64); icon.draw(Canvas(bmp))
                val px = IntArray(64 * 64); bmp.getPixels(px, 0, 64, 0, 0, 64, 64); bmp.recycle()
                val opaque = px.filter { (it ushr 24) > 200 }.toIntArray()
                if (opaque.isEmpty()) return@runCatching null
                QuantizerCelebi.quantize(opaque, 12).entries
                    .filter { (col, _) -> !isMono(col) }
                    .maxByOrNull { it.value }?.key?.let { it or 0xFF000000.toInt() }
            }.getOrNull()
        }
    }

    /** Clears cached icon/theme colours (after an app update, or from Settings). */
    fun clearAppCaches() { synchronized(themeCache) { themeCache.clear() }; synchronized(iconCache) { iconCache.clear() } }

    /** White or near-black, whichever reads better on [bg] (always ≥ 3:1 for one of them). */
    fun onColor(bg: Int): Int {
        val l = androidx.core.graphics.ColorUtils.calculateLuminance(bg or 0xFF000000.toInt())
        return if ((1.05) / (l + 0.05) >= (l + 0.05) / (0.0175 + 0.05)) android.graphics.Color.WHITE else 0xFF141414.toInt()
    }

    // ---- Colour identification ("what colour is this?")

    data class Described(val name: String, val hex: String, val rgb: String, val hsl: String)

    fun describe(argb: Int): Described {
        val r = (argb shr 16) and 0xFF; val g = (argb shr 8) and 0xFF; val b = argb and 0xFF
        val hsl = FloatArray(3); androidx.core.graphics.ColorUtils.RGBToHSL(r, g, b, hsl)
        val lab = DoubleArray(3); androidx.core.graphics.ColorUtils.colorToLAB(argb, lab)
        val name = ColorNames.all.minBy { (_, v) ->
            val l2 = DoubleArray(3); androidx.core.graphics.ColorUtils.colorToLAB(v, l2)
            androidx.core.graphics.ColorUtils.distanceEuclidean(lab, l2)
        }.first
        return Described(name, "#%02X%02X%02X".format(r, g, b), "$r, $g, $b",
            "${hsl[0].toInt()}°, ${(hsl[1] * 100).toInt()}%, ${(hsl[2] * 100).toInt()}%")
    }

    fun parseHex(s: String): Int? {
        val h = s.trim().removePrefix("#")
        if (!Regex("[0-9a-fA-F]{6}").matches(h)) return null
        return (0xFF000000 or h.toLong(16)).toInt()
    }
}
