package app.trace

import android.content.Context
import android.content.SharedPreferences
import app.trace.models.CatalogModel
import app.trace.models.ModelCatalog
import app.trace.models.ModelKind
import app.trace.models.ModelStore

/** Off, show while typing (keyboard / text field active), or always. */
enum class BubbleMode(val label: String) { OFF("Off"), TYPING("When typing"), ALWAYS("Always") }

enum class BubbleSize(val dp: Int, val label: String) { SMALL(40, "Small"), MEDIUM(48, "Medium"), LARGE(56, "Large") }

enum class AppTheme(val label: String) { TRACE("Trace"), MATERIAL_YOU("Material You"), CUSTOM("Custom") }
/** Bubble colour (beta): today's dark bubble, Trace's colour, wallpaper, a picked colour, or the app in front. */
enum class BubbleColor(val label: String) {
    DEFAULT("Default"), TRACE("Trace's colour"), MATERIAL_YOU("Material You"), PICK("Pick a colour"), MATCH_APP("Match the app")
}
enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }
enum class AppIcon(val label: String, val alias: String) {
    FOUNTAIN("Fountain pen", "app.trace.ui.LauncherFountain"),
    ROLLERBALL("Rollerball", "app.trace.ui.LauncherRollerball"),
}

/**
 * Non-sensitive preferences (UI, bubble, model choices). Never holds audio or
 * transcripts. Anything that reveals usage (stats, per-app insertion log) lives
 * in the AES-256-GCM encrypted store (app.trace.security.SecurePrefs) instead.
 */
object Settings {
    private const val FILE = "trace_settings"
    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // ---- Models
    /** Selected speech model; falls back to a bundled/installed one. */
    fun speechModel(c: Context): CatalogModel {
        val saved = ModelCatalog.byId(prefs(c).getString("speech_model", null))
        if (saved != null && saved.kind == ModelKind.SPEECH && ModelStore.isAvailable(c, saved)) return saved
        return (ModelCatalog.speech + ModelCatalog.tinyForTests).firstOrNull { ModelStore.isAvailable(c, it) }
            ?: ModelCatalog.speech.first()
    }
    fun setSpeechModel(c: Context, id: String) = prefs(c).edit().putString("speech_model", id).apply()

    /** Selected cleanup model, or null when cleanup is off (default). */
    fun cleanupModel(c: Context): CatalogModel? {
        if (!prefs(c).getBoolean("cleanup_enabled", false)) return null
        val m = ModelCatalog.byId(prefs(c).getString("cleanup_model", null)) ?: return null
        return m.takeIf { it.kind == ModelKind.CLEANUP && ModelStore.isInstalled(c, it) }
    }
    fun cleanupModelId(c: Context): String? = prefs(c).getString("cleanup_model", null)
    fun cleanupEnabled(c: Context) = prefs(c).getBoolean("cleanup_enabled", false)
    fun setCleanup(c: Context, enabled: Boolean, id: String?) =
        prefs(c).edit().putBoolean("cleanup_enabled", enabled).putString("cleanup_model", id).apply()

    /** RAM measured on this phone after a model loaded (MB), replacing the catalog estimate. */
    fun measuredRam(c: Context, id: String): Int? = prefs(c).getInt("ram_$id", -1).takeIf { it > 0 }
    fun setMeasuredRam(c: Context, id: String, mb: Int) = prefs(c).edit().putInt("ram_$id", mb).apply()

    // ---- Downloads (full flavor only)
    /** Master switch for the model downloader. Off by default; turns itself off after downloads. */
    fun downloadsAllowed(c: Context) = prefs(c).getBoolean("downloads_allowed", false)
    fun setDownloadsAllowed(c: Context, v: Boolean) = prefs(c).edit().putBoolean("downloads_allowed", v).apply()
    fun wifiOnly(c: Context) = prefs(c).getBoolean("wifi_only", true)
    fun setWifiOnly(c: Context, v: Boolean) = prefs(c).edit().putBoolean("wifi_only", v).apply()

    // ---- Appearance
    fun theme(c: Context) = runCatching { AppTheme.valueOf(prefs(c).getString("theme", "TRACE")!!) }.getOrDefault(AppTheme.TRACE)
    fun setTheme(c: Context, v: AppTheme) = prefs(c).edit().putString("theme", v.name).apply()
    fun themeMode(c: Context) = runCatching { ThemeMode.valueOf(prefs(c).getString("theme_mode", "SYSTEM")!!) }.getOrDefault(ThemeMode.SYSTEM)
    fun setThemeMode(c: Context, v: ThemeMode) = prefs(c).edit().putString("theme_mode", v.name).apply()
    /** Seed for the Custom theme (Settings → Appearance → Colour). */
    fun accentSeed(c: Context) = prefs(c).getInt("accent_seed", app.trace.ui.Palette.TRACE)
    fun setAccentSeed(c: Context, v: Int) = prefs(c).edit().putInt("accent_seed", v).apply()
    fun bubbleColor(c: Context) = runCatching { BubbleColor.valueOf(prefs(c).getString("bubble_color", "DEFAULT")!!) }.getOrDefault(BubbleColor.DEFAULT)
    fun setBubbleColor(c: Context, v: BubbleColor) = prefs(c).edit().putString("bubble_color", v.name).apply()
    /** Opt-in: keep (heard, typed, corrected) examples for training. Off by default. */
    fun collectExamples(c: Context) = prefs(c).getBoolean("collect_examples", false)
    fun setCollectExamples(c: Context, v: Boolean) = prefs(c).edit().putBoolean("collect_examples", v).apply()
    /** "Match the app": your own colour for an app (pkg -> 0xRRGGBB). */
    fun appColorOverride(c: Context, pkg: String): Int? =
        prefs(c).getString("app_color_$pkg", null)?.toIntOrNull(16)?.let { it or 0xFF000000.toInt() }
    fun setAppColorOverride(c: Context, pkg: String, argb: Int?) = prefs(c).edit().apply {
        if (argb == null) remove("app_color_$pkg") else putString("app_color_$pkg", "%06X".format(argb and 0xFFFFFF))
    }.apply()
    fun bubbleSeed(c: Context) = prefs(c).getInt("bubble_seed", app.trace.ui.Palette.TRACE)
    fun setBubbleSeed(c: Context, v: Int) = prefs(c).edit().putInt("bubble_seed", v).apply()
    /** Dark mode in pure black for Material You / Custom (OLED). On by default. */
    fun pureBlack(c: Context) = prefs(c).getBoolean("pure_black", true)
    fun setPureBlack(c: Context, v: Boolean) = prefs(c).edit().putBoolean("pure_black", v).apply()
    fun appIcon(c: Context) = runCatching { AppIcon.valueOf(prefs(c).getString("app_icon", "FOUNTAIN")!!) }.getOrDefault(AppIcon.FOUNTAIN)
    fun setAppIcon(c: Context, v: AppIcon) = prefs(c).edit().putString("app_icon", v.name).apply()

    // ---- Privacy
    fun secureScreens(c: Context) = prefs(c).getBoolean("secure_screens", false)
    fun setSecureScreens(c: Context, v: Boolean) = prefs(c).edit().putBoolean("secure_screens", v).apply()
    fun appLock(c: Context) = prefs(c).getBoolean("app_lock", false)
    fun setAppLock(c: Context, v: Boolean) = prefs(c).edit().putBoolean("app_lock", v).apply()

    // ---- Context
    /** Names visible on screen fix sound-alikes in that dictation (in memory only). */
    fun screenContext(c: Context) = prefs(c).getBoolean("screen_context", true)
    fun setScreenContext(c: Context, v: Boolean) = prefs(c).edit().putBoolean("screen_context", v).apply()
    /** Memory notes are used for names and the cleanup prompt. */
    fun memoryEnabled(c: Context) = prefs(c).getBoolean("memory_enabled", true)
    fun setMemoryEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean("memory_enabled", v).apply()

    // ---- Bubble
    fun bubbleMode(c: Context): BubbleMode {
        val p = prefs(c)
        p.getString("bubble_mode", null)?.let { return runCatching { BubbleMode.valueOf(it) }.getOrDefault(BubbleMode.TYPING) }
        return when {
            !p.getBoolean("bubble_enabled", true) -> BubbleMode.OFF
            p.getBoolean("always_show", false) -> BubbleMode.ALWAYS
            else -> BubbleMode.TYPING
        }
    }
    /** Changing the mode also ends any snooze (so the bubble visibly comes back). */
    fun setBubbleMode(c: Context, m: BubbleMode) = prefs(c).edit().putString("bubble_mode", m.name).putLong("snooze_until_wall", 0L).apply()
    fun shrinkWhenIdle(c: Context) = prefs(c).getBoolean("shrink_idle", true)
    fun setShrinkWhenIdle(c: Context, v: Boolean) = prefs(c).edit().putBoolean("shrink_idle", v).putLong("snooze_until_wall", 0L).apply()
    fun haptics(c: Context) = prefs(c).getBoolean("haptics", true)
    fun setHaptics(c: Context, v: Boolean) = prefs(c).edit().putBoolean("haptics", v).apply()
    fun bubbleSize(c: Context) = runCatching { BubbleSize.valueOf(prefs(c).getString("bubble_size", "MEDIUM")!!) }.getOrDefault(BubbleSize.MEDIUM)
    fun setBubbleSize(c: Context, v: BubbleSize) = prefs(c).edit().putString("bubble_size", v.name).putLong("snooze_until_wall", 0L).apply()
    fun bubbleY(c: Context) = prefs(c).getFloat("bubble_y", 0.55f)
    fun bubbleRight(c: Context) = prefs(c).getBoolean("bubble_right", true)
    fun setBubblePos(c: Context, yFrac: Float, right: Boolean) =
        prefs(c).edit().putFloat("bubble_y", yFrac).putBoolean("bubble_right", right).apply()

    /** Snooze end as wall-clock time, so it survives process restarts and reboots correctly. */
    fun snoozedUntil(c: Context) = prefs(c).getLong("snooze_until_wall", 0L)
    fun setSnoozedUntil(c: Context, wallMillis: Long) = prefs(c).edit().putLong("snooze_until_wall", wallMillis).apply()
    fun isSnoozed(c: Context) = System.currentTimeMillis() < snoozedUntil(c)

    // ---- Insertion
    /** Apps where Trace should paste instead of setting text (user override). */
    fun pasteModeApps(c: Context): Set<String> = prefs(c).getStringSet("paste_mode_apps", emptySet()).orEmpty()
    fun setPasteMode(c: Context, pkg: String, on: Boolean) {
        val s = pasteModeApps(c).toMutableSet(); if (on) s += pkg else s -= pkg
        prefs(c).edit().putStringSet("paste_mode_apps", s).apply()
    }

    // ---- Onboarding
    fun onboardingDone(c: Context) = prefs(c).getBoolean("onboarding_done", false)
    fun setOnboardingDone(c: Context, v: Boolean) = prefs(c).edit().putBoolean("onboarding_done", v).apply()
    fun manualStepDone(c: Context, step: String) = prefs(c).getBoolean("step_$step", false)
    fun setManualStepDone(c: Context, step: String, v: Boolean) = prefs(c).edit().putBoolean("step_$step", v).apply()
}
