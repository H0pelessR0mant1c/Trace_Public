package app.trace.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.BubbleSize
import app.trace.Settings
import app.trace.bubble.TraceAccessibilityService
import app.trace.data.DictEntry
import app.trace.data.HistoryEntry
import app.trace.data.Snippet
import app.trace.data.TraceData
import app.trace.service.DictationHost
import app.trace.service.DictationService
import app.trace.service.DictationState
import app.trace.service.Watchdog


@Composable
fun SetupScreen(onFinish: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Set up Trace", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Talk instead of type, in any app. Everything runs on this phone — Trace has no internet access.",
            style = MaterialTheme.typography.bodyMedium)
        key(tick) {
            Setup.steps.forEachIndexed { i, step ->
                val done = Setup.isDone(ctx, step)
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(26.dp).background(if (done) Accent else Color.Gray.copy(alpha = 0.35f), CircleShape), contentAlignment = Alignment.Center) {
                                Text(if (done) "✓" else "${i + 1}", color = Color.White, fontSize = 13.sp)
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(step.title + if (!step.required) "  (recommended)" else "", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        }
                        Text(step.why, style = MaterialTheme.typography.bodySmall)
                        if (!done) {
                            step.how.forEachIndexed { n, line -> Text("${n + 1}. $line", style = MaterialTheme.typography.bodyMedium) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    when (step.key) {
                                        "mic" -> perm.launch(Manifest.permission.RECORD_AUDIO)
                                        "notifications" -> if (Build.VERSION.SDK_INT >= 33) perm.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        "recents" -> { Settings.setManualStepDone(ctx, step.key, true); tick++ }
                                        else -> Setup.intentFor(ctx, step)?.let { runCatching { ctx.startActivity(it) } }
                                    }
                                }) { Text(step.action) }
                                if (!step.auto || step.key == "restricted") OutlinedButton(onClick = { Settings.setManualStepDone(ctx, step.key, true); tick++ }) { Text("Mark done") }
                            }
                        }
                    }
                }
            }
            val ready = Setup.requiredDone(ctx)
            Button(onClick = { Settings.setOnboardingDone(ctx, true); onFinish() }, enabled = ready, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text(if (ready) "Finish — try it in any app" else "Finish the required steps first")
            }
            if (!ready) TextButton(onClick = { Settings.setOnboardingDone(ctx, true); onFinish() }) { Text("Skip for now") }
        }
    }
}

