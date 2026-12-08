package app.trace.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.trace.Settings
import app.trace.service.DictationHost
import app.trace.service.DictationService
import app.trace.service.Watchdog

class MainActivity : FragmentActivity() {
    /** Bumped when appearance settings change, so the theme recomposes. */
    val themeVersion = mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Watchdog.schedule(this)
        setContent {
            val v by themeVersion
            val ctx = LocalContext.current
            val theme = remember(v) { Settings.theme(ctx) }
            val mode = remember(v) { Settings.themeMode(ctx) }
            TraceTheme(theme, mode) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Root() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // In the foreground, starting the microphone service is always allowed.
        // Start the microphone service only after the first frame is drawn: Android kills
        // the app if startForeground() doesn't follow startForegroundService() within ~10 s,
        // and a main thread busy with the first composition could delay it (seen on a slow emulator).
        window.decorView.post {
            if (!DictationService.running && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                DictationService.start(this)
            }
        }
        DictationHost.connect()
    }

    override fun onStop() {
        super.onStop()
        AppLock.lock()
    }

    fun setSecure(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun unlock(onDone: (Boolean) -> Unit) {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { AppLock.unlocked = true; onDone(true) }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { onDone(false) }
        })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Trace")
            .setSubtitle("History and Dictionary are locked")
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            .build())
    }
}

/** UI-level lock for History and Dictionary (the bubble keeps working while locked). */
object AppLock {
    @Volatile var unlocked = false
    fun lock() { unlocked = false }
}

const val EXTRA_OPEN = "app.trace.OPEN"

private enum class Screen(val label: String) { HOME("Home"), HISTORY("History"), DICTIONARY("Dictionary"), SETTINGS("Settings") }

@Composable
private fun Root() {
    val ctx = LocalContext.current
    val activity = ctx as MainActivity
    var setup by rememberSaveable { mutableStateOf(!Settings.onboardingDone(ctx)) }
    // Reopened by the icon switcher: land back on the page the user was on.
    val reopen = remember { activity.intent?.getStringExtra(EXTRA_OPEN)?.takeIf { it == "appearance" } }
    var sub by rememberSaveable { mutableStateOf(reopen) }
    var screen by rememberSaveable { mutableStateOf(if (reopen != null) Screen.SETTINGS else Screen.HOME) }

    if (setup) {
        BackHandler(Settings.onboardingDone(ctx)) { setup = false }
        SetupScreen { setup = false }
        return
    }
    sub?.let { page ->
        BackHandler { sub = null }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            TextButton(onClick = { sub = null }) { Text("‹ Settings") }
            Box(Modifier.weight(1f)) {
                when (page) {
                    "models" -> ModelsScreen()
                    "appearance" -> AppearanceScreen { activity.themeVersion.value++ }
                    "bubble" -> BubbleSettingsScreen()
                    "privacy" -> PrivacyScreen()
                    "diagnostics" -> DiagnosticsScreen()
                }
            }
        }
        return
    }

    // FLAG_SECURE on the screens that show your words, if enabled.
    val sensitive = screen == Screen.HISTORY || screen == Screen.DICTIONARY
    DisposableEffect(sensitive) {
        activity.setSecure(sensitive && Settings.secureScreens(ctx))
        onDispose { activity.setSecure(false) }
    }

    // Edge-to-edge means Android doesn't resize the window for the keyboard: pad for it here,
    // and hide the tab bar while typing so the field you're in stays visible.
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val typing = androidx.compose.foundation.layout.WindowInsets.isImeVisible
    Column(Modifier.fillMaxSize().statusBarsPadding().then(if (typing) Modifier.imePadding() else Modifier)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (screen) {
                Screen.HOME -> HomeScreen(onSetup = { setup = true }, onModels = { sub = "models" })
                Screen.HISTORY -> Locked { HistoryScreen() }
                Screen.DICTIONARY -> Locked { DictionaryScreen() }
                Screen.SETTINGS -> SettingsScreen(onSetup = { setup = true }, onOpen = { sub = it })
            }
        }
        if (!typing) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).navigationBarsPadding()) {
            PillTabs(Screen.entries.map { it.label }, screen.ordinal, { screen = Screen.entries[it] })
        }
    }
}

@Composable
private fun Locked(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    var unlocked by remember { mutableStateOf(!Settings.appLock(ctx) || AppLock.unlocked) }
    if (unlocked) { content(); return }
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Locked", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("History and Dictionary need your fingerprint, face or screen lock.", style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(vertical = 12.dp))
        Button(onClick = { (ctx as MainActivity).unlock { ok -> unlocked = ok } }) { Text("Unlock") }
    }
}
