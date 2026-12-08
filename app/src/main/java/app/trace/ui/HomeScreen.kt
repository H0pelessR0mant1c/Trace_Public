package app.trace.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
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
import app.trace.BubbleMode
import app.trace.Settings
import app.trace.bubble.TraceAccessibilityService
import app.trace.data.TraceData
import app.trace.llm.LlmClient
import app.trace.models.RamBudget
import app.trace.service.DictationHost
import app.trace.service.DictationState
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HomeScreen(onSetup: () -> Unit, onModels: () -> Unit) {
    val ctx = LocalContext.current
    val state by DictationHost.state.collectAsStateWithLifecycle()
    val stats = rememberTraceData()?.stats?.collectAsStateWithLifecycle()?.value ?: app.trace.data.Stats(0, 0, 0)
    val llm by LlmClient.status.collectAsStateWithLifecycle()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    var bubbleMode by remember { mutableStateOf(Settings.bubbleMode(ctx)) }
    var tryText by rememberSaveable { mutableStateOf("") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Trace", fontSize = 32.sp, fontWeight = FontWeight.Bold)
        key(tick) {
            val setupOk = Setup.requiredDone(ctx)
            val snoozed = Settings.isSnoozed(ctx)
            val (title, body) = when {
                !setupOk -> "Setup isn't finished" to "The bubble needs a couple of permissions."
                snoozed -> "Bubble snoozed" to "Hidden until ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(Settings.snoozedUntil(ctx)))}. Shake your phone or tap Show now."
                state is DictationState.Loading -> "Loading speech model…" to (state as DictationState.Loading).message
                state is DictationState.Error -> "Something's wrong" to (state as DictationState.Error).message
                else -> "Ready" to "Tap any text field — the bubble appears. Tap it and talk."
            }
            val warn = !setupOk || state is DictationState.Error
            Card(colors = CardDefaults.cardColors(containerColor = if (warn) MaterialTheme.colorScheme.errorContainer else Accent.copy(alpha = 0.16f)),
                modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                    Text(body, style = MaterialTheme.typography.bodyMedium)
                    if (!setupOk) Button(onClick = onSetup) { Text("Continue setup") }
                    if (snoozed) Button(onClick = {
                        Settings.setSnoozedUntil(ctx, 0)
                        app.trace.bubble.SnoozeNotifier.cancel(ctx)
                        TraceAccessibilityService.instance?.bubble?.unsnooze(); tick++
                    }) { Text("Show now") }
                }
            }
        }

        Text("Dictation bubble", fontWeight = FontWeight.SemiBold)
        PillTabs(BubbleMode.entries.map { it.label }, bubbleMode.ordinal, { i ->
            bubbleMode = BubbleMode.entries[i]
            Settings.setBubbleMode(ctx, bubbleMode)
            TraceAccessibilityService.refreshBubble(); tick++
        }, height = 40.dp, fontSize = 15)
        Text(when (bubbleMode) {
            BubbleMode.OFF -> "The bubble is hidden everywhere."
            BubbleMode.TYPING -> "Appears when the keyboard is up or a text field is selected. Never on password fields."
            BubbleMode.ALWAYS -> "Stays on screen everywhere (except password fields)."
        }, style = MaterialTheme.typography.bodySmall)

        key(tick) {
            val speech = Settings.speechModel(ctx)
            val cleanup = Settings.cleanupModel(ctx)
            val total = RamBudget.total(speech, cleanup) { Settings.measuredRam(ctx, it) }
            OutlinedCard(Modifier.fillMaxWidth().clickable(onClick = onModels)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Models", fontWeight = FontWeight.SemiBold)
                    Text("Speech: ${speech.name}", style = MaterialTheme.typography.bodyMedium)
                    Text("Cleanup: ${cleanup?.name ?: "off"}" + if (cleanup != null && llm.state == 2) " · loaded" else "", style = MaterialTheme.typography.bodyMedium)
                    Text("RAM: ${RamBudget.format(total.modelsMb)} of ${RamBudget.format(RamBudget.BUDGET_MB)} budget · all on this phone",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Words", "%,d".format(stats.words), Modifier.weight(1f))
            StatCard("WPM", if (stats.wpm > 0) "${stats.wpm}" else "—", Modifier.weight(1f))
            StatCard("Dictations", "%,d".format(stats.utterances), Modifier.weight(1f))
        }
        Text("Try it", fontWeight = FontWeight.SemiBold)
        // Scroll the field above the keyboard once it has slid up (the screen shrinks with it).
        val bring = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
        var focused by remember { mutableStateOf(false) }
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        val ime = androidx.compose.foundation.layout.WindowInsets.isImeVisible
        LaunchedEffect(focused, ime, tryText.length) { if (focused && ime) { kotlinx.coroutines.delay(250); bring.bringIntoView() } }
        OutlinedTextField(tryText, { tryText = it },
            Modifier.fillMaxWidth().heightIn(min = 120.dp)
                .bringIntoViewRequester(bring)
                .onFocusChanged { focused = it.isFocused }.semantics { testTagsAsResourceId = true }.testTag("trace_try_field"),
            placeholder = { Text("Tap here, then tap the bubble and speak") })
    }
}

@Composable
fun StatCard(label: String, value: String, modifier: Modifier) {
    OutlinedCard(modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.bodySmall)
        }
    }
}
