package app.trace.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.biometric.BiometricManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.trace.AppIcon
import app.trace.AppTheme
import app.trace.BubbleSize
import app.trace.BuildConfig
import app.trace.R
import app.trace.Settings
import app.trace.ThemeMode
import app.trace.bubble.TraceAccessibilityService
import app.trace.insert.InsertionLog
import app.trace.insert.TextInserter
import app.trace.models.Downloads
import app.trace.security.KeyVault

@Composable
fun SettingsScreen(onSetup: () -> Unit, onOpen: (String) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Entry("Models", "Speech and cleanup models, RAM, downloads and import") { onOpen("models") }
        Entry("Bubble", "Size, haptics, shrink, per-app paste mode") { onOpen("bubble") }
        Entry("Appearance", "Theme, Material You, app icon") { onOpen("appearance") }
        Entry("Privacy & security", "Encryption, app lock, screenshots, network") { onOpen("privacy") }
        Entry("Setup guide", "Permissions and Honor settings") { onSetup() }
        Entry("Diagnostics", "Test, benchmark (incl. Wispr comparison), crash reports") { onOpen("diagnostics") }
        AboutCard()
        Text("Trace ${BuildConfig.VERSION_NAME} · ${if (Downloads.backend.available) "full build" else "offline build"}",
            style = MaterialTheme.typography.labelSmall)
    }
}

/** Who made Trace. Same wording as the README's "Credits". */
@Composable
private fun AboutCard() {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("About", fontWeight = FontWeight.SemiBold)
            CREDITS.forEach { (who, roles) ->
                Text(who, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(roles, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private val CREDITS = listOf(
    "Hopeless Romantic" to "Ideation & Product Direction · Design · QA & Real-World Testing · Model Training",
    "Claude (Anthropic)" to "Development · Model Research & Evaluation · Test Tooling · Security Review",
)

@Composable
private fun Entry(title: String, subtitle: String, onClick: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun ToggleRow(title: String, subtitle: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(value, onChange)
    }
}

@Composable
fun AppearanceScreen(onThemeChanged: () -> Unit) {
    val ctx = LocalContext.current
    var theme by remember { mutableStateOf(Settings.theme(ctx)) }
    var mode by remember { mutableStateOf(Settings.themeMode(ctx)) }
    var icon by remember { mutableStateOf(Settings.appIcon(ctx)) }
    var iconNote by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Appearance", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Theme", style = MaterialTheme.typography.titleMedium, color = Accent)
        PillTabs(AppTheme.entries.map { it.label }, theme.ordinal, { theme = AppTheme.entries[it]; Settings.setTheme(ctx, theme); onThemeChanged() },
            height = 40.dp, fontSize = 15)
        if (theme == AppTheme.MATERIAL_YOU) Text("Colours follow your wallpaper.", style = MaterialTheme.typography.bodySmall)
        if (theme == AppTheme.CUSTOM) {
            var seed by remember { mutableStateOf(Settings.accentSeed(ctx)) }
            Text("Pick a colour: Trace builds a full matching palette from it (light and dark), the same way Material You does from your wallpaper.",
                style = MaterialTheme.typography.bodySmall)
            ColorPicker(seed, { seed = it; Settings.setAccentSeed(ctx, it); onThemeChanged() })
        }
        Text("Mode", style = MaterialTheme.typography.titleMedium, color = Accent)
        PillTabs(ThemeMode.entries.map { it.label }, mode.ordinal, { mode = ThemeMode.entries[it]; Settings.setThemeMode(ctx, mode); onThemeChanged() },
            height = 40.dp, fontSize = 15)
        if (theme != AppTheme.TRACE) {
            var black by remember { mutableStateOf(Settings.pureBlack(ctx)) }
            ToggleRow("Pure black (OLED)", "Dark mode uses true black instead of tinted greys. Trace's own theme is always black.", black) {
                black = it; Settings.setPureBlack(ctx, it); onThemeChanged()
            }
        }
        Text("App icon", style = MaterialTheme.typography.titleMedium, color = Accent)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AppIcon.entries.forEach { a ->
                val sel = a == icon
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f).clickable {
                    if (a != icon) { IconSwitcher.apply(ctx, a); icon = a; iconNote = true }
                }) {
                    OutlinedCard(shape = RoundedCornerShape(28.dp), border = BorderStroke(if (sel) 3.dp else 1.dp, if (sel) Accent else MaterialTheme.colorScheme.outline)) {
                        Box(Modifier.size(112.dp).clip(RoundedCornerShape(28.dp))) {
                            val (bg, fg) = if (a == AppIcon.FOUNTAIN) R.drawable.ic_fountain_bg to R.drawable.ic_fountain_fg
                            else R.drawable.ic_rollerball_bg to R.drawable.ic_rollerball_fg
                            Image(painterResource(bg), null, Modifier.fillMaxSize())
                            Image(painterResource(fg), null, Modifier.fillMaxSize())
                        }
                    }
                    Text(a.label, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        if (iconNote) Text("Your launcher may take a few seconds to show the new icon. A home-screen shortcut to the old icon stops " +
            "working: drag Trace back from the app drawer.", style = MaterialTheme.typography.bodySmall)
        Text("Both icons have light and dark versions and a Material You version for themed icons.", style = MaterialTheme.typography.bodySmall)
    }
}

/** Switches the launcher icon: enable the new alias first so there is never zero launchers. */
object IconSwitcher {
    /**
     * Enables the new launcher alias and disables the other. Android removes any task whose root
     * is a disabled alias, so Trace is first reopened in a new task through the new alias (on the
     * Appearance page), the old task is closed, and only then is the old alias disabled.
     */
    fun apply(c: Context, to: AppIcon) {
        val app = c.applicationContext
        val pm = app.packageManager
        pm.setComponentEnabledSetting(ComponentName(app, to.alias), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        Settings.setAppIcon(app, to)
        val activity = c as? android.app.Activity
        runCatching {
            app.startActivity(android.content.Intent(android.content.Intent.ACTION_MAIN)
                .setComponent(ComponentName(app, to.alias))
                .putExtra(EXTRA_OPEN, "appearance")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
            activity?.finishAndRemoveTask()
        }
        // One pending clean-up at a time, and it reads the choice when it runs: switching twice within 1.5 s used to
        // disable both entries (0.5), leaving Trace with no launcher icon at all.
        handler.removeCallbacksAndMessages(TOKEN)
        handler.postDelayed({ disableOthers(app) }, TOKEN, 1_500)
    }

    private val handler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val TOKEN = Any()

    private fun disableOthers(app: Context) {
        val chosen = Settings.appIcon(app)
        val pm = app.packageManager
        setEnabled(pm, app, chosen, true)
        AppIcon.entries.filter { it != chosen }.forEach { setEnabled(pm, app, it, false) }
    }

    /**
     * Called at every app start (including when the accessibility service starts the process): makes sure the chosen
     * launcher entry is enabled, so an icon can never stay lost.
     */
    fun ensureLauncherEntry(c: Context) {
        val app = c.applicationContext
        val pm = app.packageManager
        val chosen = Settings.appIcon(app)
        val state = pm.getComponentEnabledSetting(ComponentName(app, chosen.alias))
        val enabled = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
            (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && chosen == AppIcon.FOUNTAIN)
        if (!enabled) setEnabled(pm, app, chosen, true)
    }

    private fun setEnabled(pm: PackageManager, app: Context, icon: AppIcon, on: Boolean) = runCatching {
        pm.setComponentEnabledSetting(ComponentName(app, icon.alias),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP)
    }
}

@Composable
fun BubbleSettingsScreen() {
    val ctx = LocalContext.current
    var shrink by remember { mutableStateOf(Settings.shrinkWhenIdle(ctx)) }
    var haptic by remember { mutableStateOf(Settings.haptics(ctx)) }
    var size by remember { mutableStateOf(Settings.bubbleSize(ctx)) }
    var paste by remember { mutableStateOf(Settings.pasteModeApps(ctx)) }
    val apps = remember { (InsertionLog.apps(ctx) + paste).distinct().sorted() }
    fun changed() = TraceAccessibilityService.refreshBubble()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Bubble", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("When the bubble shows is set on the Home screen (Off / When typing / Always).", style = MaterialTheme.typography.bodySmall)
        ToggleRow("Shrink when idle", "Tuck the bubble halfway into the edge after a few seconds", shrink) { shrink = it; Settings.setShrinkWhenIdle(ctx, it); changed() }
        ToggleRow("Haptic feedback", "Vibrate when dictation starts and stops", haptic) { haptic = it; Settings.setHaptics(ctx, it) }
        Text("Size")
        PillTabs(BubbleSize.entries.map { it.label }, size.ordinal, { size = BubbleSize.entries[it]; Settings.setBubbleSize(ctx, size); changed() },
            height = 38.dp, fontSize = 15)
        Text("Hide it for 10 minutes: drag it onto the ✕ at the bottom and hold until the ring fills (it turns red). " +
            "Shake your phone or tap “Show now” in the notification to bring it back.", style = MaterialTheme.typography.bodySmall)
        Text("Colour (beta)", style = MaterialTheme.typography.titleMedium, color = Accent)
        var bColor by remember { mutableStateOf(Settings.bubbleColor(ctx)) }
        app.trace.BubbleColor.entries.forEach { opt ->
            Row(Modifier.fillMaxWidth().clickable { bColor = opt; Settings.setBubbleColor(ctx, opt); changed() }.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(bColor == opt, { bColor = opt; Settings.setBubbleColor(ctx, opt); changed() })
                Column {
                    Text(opt.label)
                    val hint = when (opt) {
                        app.trace.BubbleColor.DEFAULT -> "Today's dark bubble"
                        app.trace.BubbleColor.TRACE -> "The colour you picked for Trace (Appearance)"
                        app.trace.BubbleColor.MATERIAL_YOU -> "Your wallpaper's accent"
                        app.trace.BubbleColor.PICK -> "Any colour; the mic stays readable"
                        app.trace.BubbleColor.MATCH_APP -> "The colour of the app you're typing in: its brand colour, theme or icon. Black-and-white apps " +
                            "(ChatGPT, X, Notion…) get a contrasting bubble. Nothing on screen is read."
                    }
                    Text(hint, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (bColor == app.trace.BubbleColor.PICK) {
            var bSeed by remember { mutableStateOf(Settings.bubbleSeed(ctx)) }
            ColorPicker(bSeed, { bSeed = it; Settings.setBubbleSeed(ctx, it); changed() }, showPreview = false)
        }
        if (bColor == app.trace.BubbleColor.MATCH_APP) AppColorList(apps) { changed() }
        Text("Paste mode per app", style = MaterialTheme.typography.titleMedium, color = Accent)
        Text("If dictated text shows up but doesn't “stick” in an app (e.g. sharing the note is empty), switch that app to paste mode. " +
            "Notes apps with rich-text editors (Honor, Huawei, Samsung…) use it automatically.", style = MaterialTheme.typography.bodySmall)
        if (apps.isEmpty()) Text("Apps appear here after you dictate into them.", style = MaterialTheme.typography.bodySmall)
        apps.forEach { pkg ->
            val builtin = pkg in TextInserter.BUILTIN_PASTE_APPS
            ToggleRow(appLabel(ctx, pkg), if (builtin) "$pkg · always pastes" else pkg, builtin || pkg in paste) { on ->
                if (!builtin) { Settings.setPasteMode(ctx, pkg, on); paste = Settings.pasteModeApps(ctx) }
            }
        }
    }
}

/** Settings → Privacy → opt-in training examples: toggle, count, export, clear. */
@Composable
private fun TrainingExamplesSection() {
    val ctx = LocalContext.current
    val data = remember { app.trace.data.TraceData.get(ctx) }
    var on by remember { mutableStateOf(Settings.collectExamples(ctx)) }
    var askDelete by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val count by data.dao.exampleCount().collectAsState(initial = 0)
    val export = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/jsonl")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        data.launch {
            val list = examplesNow()
            note = runCatching {
                ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(app.trace.data.TrainingExamples.toJsonl(list).toByteArray()) }
                "Exported ${list.size} examples."
            }.getOrElse { "Export failed: ${it.javaClass.simpleName}" }
        }
    }
    Text("Training examples", style = MaterialTheme.typography.titleMedium, color = Accent)
    ToggleRow("Collect training examples",
        "Keeps what Trace heard, what it typed, and what you corrected it to, for training a better model on your PC. " +
            "Encrypted, at most 1,000, never sent anywhere: you export them yourself. Off by default.", on) {
        if (it) { on = true; Settings.setCollectExamples(ctx, true) }
        else { on = false; Settings.setCollectExamples(ctx, false); app.trace.data.TrainingExamples.finish(); if (count > 0) askDelete = true }
    }
    if (count > 0 || on) Text("$count kept", style = MaterialTheme.typography.bodySmall)
    if (count > 0) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { export.launch("trace-examples.jsonl") }) { Text("Export for training…") }
        OutlinedButton(onClick = { data.launch { clearExamples() }; note = "Examples deleted." }) { Text("Clear all") }
    }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (askDelete) androidx.compose.material3.AlertDialog(onDismissRequest = { askDelete = false },
        title = { Text("Delete the kept examples?") },
        text = { Text("Collecting is off. The $count examples already kept can stay (to export later) or be deleted now.") },
        confirmButton = { androidx.compose.material3.TextButton({ data.launch { clearExamples() }; askDelete = false }) { Text("Delete") } },
        dismissButton = { androidx.compose.material3.TextButton({ askDelete = false }) { Text("Keep") } })
}

/** Settings → Bubble → Match the app: each app's colour, where it comes from, and your own choice. */
@Composable
private fun AppColorList(apps: List<String>, changed: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var open by remember { mutableStateOf<String?>(null) }
    Text("Per app", style = MaterialTheme.typography.labelLarge)
    if (apps.isEmpty()) Text("Apps appear here after you dictate into them.", style = MaterialTheme.typography.bodySmall)
    apps.forEach { pkg ->
        val tint = remember(pkg, tick) { Palette.appTint(ctx, pkg) }
        Row(Modifier.fillMaxWidth().clickable { open = if (open == pkg) null else pkg }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color(tint.argb ?: 0xFF1C1B22.toInt()))
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
            Column(Modifier.weight(1f)) {
                Text(appLabel(ctx, pkg))
                Text((tint.argb?.let { "#%06X · ".format(it and 0xFFFFFF) } ?: "") + tint.source.label +
                    if (tint.contrast) " (contrast)" else "", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (open == pkg) {
            ColorPicker(tint.argb ?: Palette.TRACE, { Settings.setAppColorOverride(ctx, pkg, it); tick++; changed() }, showPreview = false)
            if (tint.source == Palette.TintSource.YOURS) androidx.compose.material3.TextButton({
                Settings.setAppColorOverride(ctx, pkg, null); tick++; changed()
            }) { Text("Use the automatic colour") }
        }
    }
}

private fun appLabel(c: Context, pkg: String): String = runCatching {
    c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

@Composable
fun PrivacyScreen() {
    val ctx = LocalContext.current
    var secure by remember { mutableStateOf(Settings.secureScreens(ctx)) }
    var lock by remember { mutableStateOf(Settings.appLock(ctx)) }
    val canAuth = remember {
        BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }
    val level = remember { KeyVault.securityLevel(ctx) }
    var cleared by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Privacy & security", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Encryption", fontWeight = FontWeight.SemiBold)
                Text("History, Dictionary and Snippets: SQLCipher, AES-256 with HMAC-SHA512 per page.", style = MaterialTheme.typography.bodySmall)
                Text("Usage data (per-app log, stats): AES-256-GCM, unique random 96-bit IV per write.", style = MaterialTheme.typography.bodySmall)
                Text("Keys: Android Keystore, non-exportable · ${level.label}.", style = MaterialTheme.typography.bodySmall)
                Text("Models: SHA-256 + SHA-512 checked in full after download or import, then at load against a Keystore-sealed record " +
                    "(any change in the files forces a full check), and in full weekly while charging. Audio is never written to storage.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        ToggleRow("Lock History and Dictionary", if (canAuth) "Fingerprint, face or screen lock to open them" else "Set up a screen lock on this phone first", lock) {
            if (canAuth) { lock = it; Settings.setAppLock(ctx, it) }
        }
        ToggleRow("Hide History and Dictionary from screenshots", "Also hides them in Recents. Off by default so you can screenshot bugs.", secure) {
            secure = it; Settings.setSecureScreens(ctx, it)
        }
        var screenCtx by remember { mutableStateOf(Settings.screenContext(ctx)) }
        ToggleRow("Use names on screen", "While you dictate, names visible in the app (chat title, contacts) fix sound-alikes, " +
            "like Ray → Rae in a chat with Rae. Read on the phone for that one dictation, never stored.", screenCtx) {
            screenCtx = it; Settings.setScreenContext(ctx, it)
        }
        var mem by remember { mutableStateOf(Settings.memoryEnabled(ctx)) }
        var wiped by remember { mutableStateOf(false) }
        ToggleRow("Use Memory", "Notes in Dictionary → Memory help with names and pronouns. Encrypted, on this phone only.", mem) {
            mem = it; Settings.setMemoryEnabled(ctx, it)
        }
        OutlinedButton(onClick = { app.trace.data.TraceData.get(ctx).launch { clearMemory() }; wiped = true }) {
            Text(if (wiped) "Memory wiped" else "Wipe Memory")
        }
        OutlinedButton(onClick = { InsertionLog.clear(ctx); cleared = true }) { Text(if (cleared) "Per-app log cleared" else "Clear per-app insertion log") }
        TrainingExamplesSection()
        Text(if (Downloads.backend.available)
            "Network: this full build can reach Hugging Face only to download vetted models, only while you allow it (Settings → Models). " +
                "Nothing else in Trace can use the network — a build check enforces it."
        else "Network: this offline build has no internet permission at all; Android enforces it.", style = MaterialTheme.typography.bodySmall)
    }
}
