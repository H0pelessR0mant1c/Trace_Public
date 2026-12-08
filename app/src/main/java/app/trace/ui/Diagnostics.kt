package app.trace.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.Settings
import app.trace.bench.BenchEntry
import app.trace.bench.BenchSession
import app.trace.bench.Wer
import app.trace.bubble.TraceAccessibilityService
import app.trace.llm.LlmClient
import app.trace.models.download.NetworkProbe
import app.trace.security.KeyVault
import app.trace.service.DictationHost
import app.trace.service.DictationService
import app.trace.service.DictationState
import app.trace.service.MemoryProbe
import app.trace.text.TextPipeline

@Composable
fun DiagnosticsScreen() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        PillTabs(listOf("Test", "Benchmark", "Debug"), tab, { tab = it }, height = 38.dp, fontSize = 15)
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp)) {
            when (tab) {
                0 -> TestScreen()
                1 -> BenchScreen()
                else -> DebugScreen()
            }
        }
    }
}

@Composable
private fun StateLine() {
    val state by DictationHost.state.collectAsStateWithLifecycle()
    val text = when (val s = state) {
        is DictationState.Loading -> "${s.message}… ${(s.progress * 100).toInt()}%"
        is DictationState.Error -> "Error: ${s.message}"
        else -> "${DictationHost.modelName}: ${s.javaClass.simpleName}"
    }
    Text(text, style = MaterialTheme.typography.bodyMedium)
    if (state is DictationState.Error || state is DictationState.Unloaded) {
        val ctx = LocalContext.current
        OutlinedButton(onClick = { DictationService.start(ctx); DictationHost.connect() }) { Text("Retry loading model") }
    }
    DictationService.lastStartError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun TestScreen() {
    val state by DictationHost.state.collectAsStateWithLifecycle()
    val level by DictationHost.level.collectAsStateWithLifecycle()
    val partial by DictationHost.partial.collectAsStateWithLifecycle()
    val last by DictationHost.lastResult.collectAsStateWithLifecycle()
    val streaming by DictationHost.streaming.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StateLine()
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            MicButton(state, level, { DictationHost.startListening() }, DictationHost::stopListening)
        }
        Text("Tap to start, tap again to stop — or press and hold, release to stop." +
            if (!streaming) " This model transcribes when you stop (no live text)." else "", style = MaterialTheme.typography.bodySmall)
        OutlinedCard(Modifier.fillMaxWidth()) { Text(partial.ifEmpty { "…" }, Modifier.padding(12.dp), fontSize = 18.sp) }
        last?.let { r ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Release → text: ${r.releaseToTextMs} ms  (final decode ${r.finalDecodeMs} ms)", fontFamily = FontFamily.Monospace)
                    Text("Audio: ${r.audioMs} ms · ${DictationHost.modelName}", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    Text("Memory: engine ${r.enginePssMb} MB + app ${r.appPssMb} MB (PSS)", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun BenchScreen() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { BenchSession.load(ctx) }
    val state by DictationHost.state.collectAsStateWithLifecycle()
    val level by DictationHost.level.collectAsStateWithLifecycle()
    val partial by DictationHost.partial.collectAsStateWithLifecycle()
    val entries by BenchSession.entries.collectAsStateWithLifecycle()
    val phrases by BenchSession.phrases.collectAsStateWithLifecycle()
    val wispr by BenchSession.wispr.collectAsStateWithLifecycle()
    var index by rememberSaveable { mutableIntStateOf(0) }
    var armed by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var editingWispr by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        var seen = DictationHost.lastResult.value
        DictationHost.lastResult.collect { r ->
            if (r != null && r !== seen && armed) {
                armed = false
                val i = index
                val ref = phrases[i]
                val speechName = DictationHost.modelName
                val cleanup = Settings.cleanupModel(ctx)
                val rules = TextPipeline.process(ctx, r.text, "", record = false)
                val ram = r.enginePssMb + r.appPssMb + (LlmClient.status.value.ramMb.takeIf { cleanup != null } ?: 0)
                fun save(final: String, cleanupMs: Long) {
                    BenchSession.record(ctx, BenchEntry("$speechName + ${cleanup?.name ?: "rules only"}", i, ref, r.text, final,
                        Wer.score(ref, r.text), Wer.score(ref, final), r.releaseToTextMs, cleanupMs, r.audioMs, ram))
                }
                if (cleanup != null) {
                    status = "Cleaning up…"
                    LlmClient.clean(rules, 10_000) { o -> save(o.text, o.ms); status = "Cleanup ${if (o.accepted) "applied" else "kept original (${o.reason})"} in ${o.ms} ms" }
                } else save(rules, 0)
                if (index < phrases.size - 1) index++
            }
            seen = r
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        StateLine()
        Text("Combination: ${DictationHost.modelName} + ${Settings.cleanupModel(ctx)?.name ?: "rules only"} (change in Settings → Models)",
            style = MaterialTheme.typography.bodySmall)
        Text("Phrase ${index + 1} of ${phrases.size} — read it naturally:", style = MaterialTheme.typography.labelLarge)
        Card(Modifier.fillMaxWidth()) { Text(phrases[index], Modifier.padding(12.dp), fontSize = 20.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { if (index > 0) index-- }) { Text("Prev") }
            OutlinedButton(onClick = { if (index < phrases.size - 1) index++ }) { Text("Next") }
            OutlinedButton(onClick = { editing = !editing }) { Text(if (editing) "Done" else "Edit phrases") }
        }
        if (editing) {
            var draft by remember { mutableStateOf(phrases.joinToString("\n")) }
            OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(), label = { Text("One phrase per line") })
            Button(onClick = {
                val p = draft.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (p.isNotEmpty()) { BenchSession.setPhrases(ctx, p); index = 0; editing = false }
            }) { Text("Save phrases (clears results)") }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            MicButton(state, level, { armed = DictationHost.startListening() }, DictationHost::stopListening)
        }
        Text(partial, fontSize = 16.sp)
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        Text("Wispr comparison", style = MaterialTheme.typography.titleSmall)
        Text("Dictate the same phrases with Wispr Flow into any note, then paste its text here, one line per phrase, in order.",
            style = MaterialTheme.typography.bodySmall)
        val ws = BenchSession.wisprScore()
        Text(if (ws == null) "No Wispr reference yet." else "Wispr Flow: WER ${"%.1f".format(ws.wer * 100)}% (${wispr.count { it.isNotBlank() }} lines)",
            fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        OutlinedButton(onClick = { editingWispr = !editingWispr }) { Text(if (editingWispr) "Done" else "Paste Wispr's text") }
        if (editingWispr) {
            var draft by remember { mutableStateOf(wispr.joinToString("\n")) }
            OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(), label = { Text("Wispr's output, one line per phrase") })
            Button(onClick = { BenchSession.setWispr(ctx, draft.lines()); editingWispr = false }) { Text("Save Wispr reference") }
        }
        HorizontalDivider()
        BenchSession.summaries().forEach { s ->
            Text("${s.combo}\n  n=${s.n}  WER raw ${"%.1f".format(s.rawWer * 100)}% → final ${"%.1f".format(s.finalWer * 100)}%" +
                "  p50 ${s.p50} ms  p90 ${s.p90} ms  RAM ${s.ramMb} MB" +
                (s.vsWispr?.let { "\n  ≈ ${"%.0f".format(it)}% of Wispr's accuracy" } ?: ""),
                fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        entries.sortedWith(compareBy({ it.combo }, { it.index })).forEach { e ->
            Text("${e.combo} #${e.index + 1}: ${e.finalScore.errors}/${e.finalScore.refWords} · ${e.releaseToTextMs} ms\n  ${e.final}", fontSize = 12.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val device = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Trace benchmark", BenchSession.report(device)))
            }, enabled = entries.isNotEmpty()) { Text("Copy report") }
            OutlinedButton(onClick = { BenchSession.clear(); index = 0 }) { Text("Clear") }
        }
        Text("Transcripts stay in memory and vanish when the app closes; summaries and the Wispr reference are stored encrypted.",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DebugScreen() {
    val ctx = LocalContext.current
    val loadInfo by DictationHost.loadInfo.collectAsStateWithLifecycle()
    val last by DictationHost.lastResult.collectAsStateWithLifecycle()
    val llm by LlmClient.status.collectAsStateWithLifecycle()
    var mem by remember { mutableStateOf(MemoryProbe.snapshot()) }
    var net by remember { mutableStateOf<String?>(null) }
    val latencies = remember { mutableStateListOf<Long>() }
    LaunchedEffect(last) { last?.let { latencies.add(0, it.releaseToTextMs); if (latencies.size > 20) latencies.removeAt(latencies.lastIndex) } }
    val checks = remember { mutableStateListOf<app.trace.selftest.CheckResult>() }
    var crash by remember { mutableStateOf(app.trace.service.CrashReports.report(ctx)) }
    val crashes by DictationHost.engineCrashes.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Self-check", style = MaterialTheme.typography.titleSmall)
        Button(onClick = {
            checks.clear()
            app.trace.selftest.SelfCheck.run(ctx) { r -> android.os.Handler(android.os.Looper.getMainLooper()).post { checks.add(r) } }
        }) { Text("Run self-check") }
        checks.forEach { c -> Text((if (c.ok) "✓ " else "✗ ") + c.name + " — " + c.detail, fontSize = 12.sp) }
        HorizontalDivider()
        Text("Crash reports (engine restarts this session: $crashes)", style = MaterialTheme.typography.titleSmall)
        Text(crash.take(3000), fontFamily = FontFamily.Monospace, fontSize = 10.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Trace crash report", crash))
            }) { Text("Copy report") }
            OutlinedButton(onClick = { app.trace.service.CrashReports.clear(ctx); crash = app.trace.service.CrashReports.report(ctx) }) { Text("Clear") }
        }
        HorizontalDivider()
        Text("Latency (release → text), last ${latencies.size}", style = MaterialTheme.typography.titleSmall)
        Text(if (latencies.isEmpty()) "—" else latencies.joinToString("  ") { "${it}ms" }, fontFamily = FontFamily.Monospace)
        if (latencies.isNotEmpty()) {
            val s = latencies.sorted()
            Text("p50 ${s[s.size / 2]} ms · max ${s.last()} ms · target < 500 ms", fontFamily = FontFamily.Monospace)
        }
        HorizontalDivider()
        Text("Memory", style = MaterialTheme.typography.titleSmall)
        Text("App process: $mem", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        OutlinedButton(onClick = { mem = MemoryProbe.snapshot() }) { Text("Refresh") }
        Text(loadInfo, fontSize = 12.sp)
        Text("Cleanup model: ${when (llm.state) { 1 -> "loading"; 2 -> "loaded"; 3 -> "error"; else -> "not loaded" }} ${llm.message}" +
            (if (llm.ramMb > 0) " · ${llm.ramMb} MB" else ""), fontSize = 12.sp)
        Text("Thermal: ${app.trace.models.ThermalGuard.label(ctx)} · threads ${app.trace.models.ThermalGuard.threads(ctx,
            app.trace.models.DeviceProfile.get(ctx).inferenceThreads)}", fontSize = 12.sp)
        val outcomes = app.trace.llm.LlmClient.recentOutcomes()
        if (outcomes.isEmpty()) Text("No cleanups yet this session.", fontSize = 12.sp)
        else {
            val applied = outcomes.count { it.accepted }
            Text("Last ${outcomes.size} cleanups: $applied applied · ${outcomes.size - applied} kept your words (no text is kept)", fontSize = 12.sp)
            val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            outcomes.forEach {
                Text("${fmt.format(java.util.Date(it.at))} · ${it.words} words${if (it.windows > 1) " in ${it.windows} parts" else ""} · " +
                    "${if (it.accepted) "applied" else "kept"} (${it.reason}) · ${it.ms} ms", fontSize = 11.sp)
            }
        }
        HorizontalDivider()
        Text("Security", style = MaterialTheme.typography.titleSmall)
        Text("Keystore key: ${KeyVault.securityLevel(ctx).label}", fontSize = 12.sp)
        HorizontalDivider()
        Text("Network", style = MaterialTheme.typography.titleSmall)
        Text("INTERNET permission: " + if (NetworkProbe.hasInternetPermission(ctx)) "present (full build: downloads only)" else "absent ✓ (offline build)", fontSize = 12.sp)
        OutlinedButton(onClick = { Thread { net = NetworkProbe.selfTest(ctx) }.start() }) { Text("Run network self-test") }
        net?.let { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
        HorizontalDivider()
        Text("Bubble decisions (newest first)", style = MaterialTheme.typography.titleSmall)
        var bubbleLog by remember { mutableStateOf(app.trace.bubble.BubbleLog.dump()) }
        OutlinedButton(onClick = { bubbleLog = app.trace.bubble.BubbleLog.dump() }) { Text("Refresh") }
        bubbleLog.ifEmpty { listOf("— nothing yet (is the Trace accessibility service on?)") }.take(15)
            .forEach { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
        HorizontalDivider()
        Text("Insertion method per app", style = MaterialTheme.typography.titleSmall)
        app.trace.insert.InsertionLog.summary(ctx).ifEmpty { listOf("— nothing inserted yet") }.forEach { Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
        HorizontalDivider()
        Text("Service running: ${DictationService.running}", fontSize = 12.sp)
        Text("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", fontSize = 12.sp)
    }
}
