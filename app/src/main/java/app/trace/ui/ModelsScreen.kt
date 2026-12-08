package app.trace.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.Settings
import app.trace.llm.LlmClient
import app.trace.models.CatalogModel
import app.trace.models.DownloadState
import app.trace.models.Downloads
import app.trace.models.ModelCatalog
import app.trace.models.ModelKind
import app.trace.models.ModelStore
import app.trace.models.RamBudget
import app.trace.models.download.NetworkProbe
import app.trace.service.DictationHost

@Composable
fun ModelsScreen() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val downloads by Downloads.backend.progress.collectAsStateWithLifecycle()
    var allowNet by remember { mutableStateOf(Settings.downloadsAllowed(ctx)) }
    var wifiOnly by remember { mutableStateOf(Settings.wifiOnly(ctx)) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var netStatus by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf<String?>(null) }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        importing = "Checking files…"
        Thread {
            val result = ModelStore.importFiles(ctx, uris) { name, p -> importing = "Checking $name… ${(p * 100).toInt()}%" }
            importing = null; info = result; tick++
        }.start()
    }

    fun select(m: CatalogModel) {
        val fit = app.trace.models.Compatibility.check(m, app.trace.models.DeviceProfile.get(ctx), ModelStore.isAvailable(ctx, m))
        if (fit.fit == app.trace.models.Fit.UNSUPPORTED) {
            info = "${m.name} can't run on this phone: ${fit.reasons.joinToString("; ")}."; return
        }
        val speech = if (m.kind == ModelKind.SPEECH) m else Settings.speechModel(ctx)
        val cleanup = if (m.kind == ModelKind.CLEANUP) m else Settings.cleanupModel(ctx)
        val total = RamBudget.total(speech, cleanup) { Settings.measuredRam(ctx, it) }
        val apply: () -> Unit = {
            if (m.kind == ModelKind.SPEECH) { Settings.setSpeechModel(ctx, m.id); DictationHost.ensureLoaded(m.id) }
            else { Settings.setCleanup(ctx, true, m.id); LlmClient.prewarm() }
            tick++
        }
        when (total.level) {
            RamBudget.Level.OVER_CAP -> info = "That combination needs about ${RamBudget.format(total.modelsMb)} of RAM, " +
                "over Trace's hard limit of ${RamBudget.format(RamBudget.CAP_MB)}. Pick a lighter speech or cleanup model."
            RamBudget.Level.OVER_BUDGET -> confirm = ("Speech (${speech.name}) and cleanup (${cleanup?.name ?: "none"}) together use about " +
                "${RamBudget.format(total.modelsMb)} of RAM — over your ${RamBudget.format(RamBudget.BUDGET_MB)} budget " +
                "(limit ${RamBudget.format(RamBudget.CAP_MB)}). Trace in total: about ${RamBudget.format(total.totalMb)}. Continue?") to apply
            RamBudget.Level.WITHIN_BUDGET -> apply()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Models", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        key(tick) { RamMeter() }
        PhoneCard()
        key(tick) {
            val runs = remember { app.trace.bench.BenchSession.storedSummaries(ctx) }
            if (runs.isNotEmpty()) OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Benchmarked on this phone", fontWeight = FontWeight.SemiBold)
                    runs.forEach { (combo, j) ->
                        val vs = j.optDouble("vsWispr", -1.0)
                        Text("$combo: WER ${"%.1f".format(j.optDouble("wer") * 100)}% · ${j.optLong("p50")} ms · ${j.optInt("ram")} MB" +
                            (if (vs > 0) " · ${"%.0f".format(vs)}% of Wispr" else ""), style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Run more in Settings → Diagnostics → Benchmark.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Text("Speech", style = MaterialTheme.typography.titleMedium, color = Accent)
        key(tick, downloads) {
            ModelCatalog.speech.forEach { m -> ModelCard(m, downloads[m.id], onUse = { select(m) }, onChanged = { tick++ },
                onNeedNet = { info = "Switch on “Internet access for downloads” below first. It switches itself off when the download finishes." }) }
        }

        Text("Cleanup (optional)", style = MaterialTheme.typography.titleMedium, color = Accent)
        Text("A small language model that tidies punctuation, capitals, fillers and broken sentences after each dictation. " +
            "Your text is inserted immediately; if the model's version arrives within 3 seconds, passes Trace's guard (no rewording, " +
            "no answers) and you haven't touched the field, it replaces it. Vetting found it does NOT reliably fix mis-heard words — " +
            "a better speech model matters more.", style = MaterialTheme.typography.bodySmall)
        key(tick) {
            var cleanupOn by remember { mutableStateOf(Settings.cleanupEnabled(ctx)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Clean up dictations", modifier = Modifier.weight(1f))
                Switch(cleanupOn, { on ->
                    val id = Settings.cleanupModelId(ctx) ?: ModelCatalog.cleanup.firstOrNull { ModelStore.isInstalled(ctx, it) }?.id
                    if (on && id == null) { info = "Download a cleanup model first." }
                    else { cleanupOn = on; Settings.setCleanup(ctx, on, id); if (on) LlmClient.prewarm() else LlmClient.unbind("switched off"); tick++ }
                })
            }
        }
        key(tick, downloads) {
            ModelCatalog.cleanup.forEach { m -> ModelCard(m, downloads[m.id], onUse = { select(m) }, onChanged = { tick++ },
                onNeedNet = { info = "Switch on “Internet access for downloads” below first." }) }
        }

        Text("Getting models", style = MaterialTheme.typography.titleMedium, color = Accent)
        if (Downloads.backend.available) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Internet access for downloads")
                    Text("Off by default. Only vetted files from Hugging Face, HTTPS (TLS 1.3), each checked against its SHA-256 and SHA-512. " +
                        "Switches itself off when downloads finish. Audio and text never use the network.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(allowNet, { allowNet = it; Settings.setDownloadsAllowed(ctx, it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Wi-Fi only", modifier = Modifier.weight(1f))
                Switch(wifiOnly, { wifiOnly = it; Settings.setWifiOnly(ctx, it) })
            }
            Text("Hard cut-off: block Trace's network at system level — on Honor: Settings → Mobile network → Data usage → " +
                "Networking apps → Trace → Wi-Fi and mobile data off. Or install the offline build over this one: same app, " +
                "your models stay, and Android itself removes Trace's internet access.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    runCatching { ctx.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }
                }) { Text("Open app settings") }
                OutlinedButton(onClick = { Thread { netStatus = NetworkProbe.selfTest(ctx) }.start() }) { Text("Check network") }
            }
            netStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        } else {
            Text("This is the offline build: Trace cannot reach the internet at all (Android enforces it). " +
                "Add models by importing the vetted files.", style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(onClick = { importer.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) { Text("Import model files…") }
        Text("Pick the files of a vetted model (e.g. encoder.int8.onnx, decoder.int8.onnx, joiner.int8.onnx, tokens.txt). " +
            "Anything that doesn't match a vetted checksum is rejected.", style = MaterialTheme.typography.bodySmall)
        importing?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }

    confirm?.let { (msg, action) ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("Over the RAM budget") }, text = { Text(msg) },
            confirmButton = { TextButton(onClick = { action(); confirm = null }) { Text("Use anyway") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
    info?.let { msg ->
        AlertDialog(onDismissRequest = { info = null }, text = { Text(msg) }, confirmButton = { TextButton(onClick = { info = null }) { Text("OK") } })
    }
}

@Composable
private fun RamMeter() {
    val ctx = LocalContext.current
    val speech = Settings.speechModel(ctx)
    val cleanup = Settings.cleanupModel(ctx)
    val t = RamBudget.total(speech, cleanup) { Settings.measuredRam(ctx, it) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("RAM: ${RamBudget.format(t.modelsMb)} for models", fontWeight = FontWeight.SemiBold)
            val scale = RamBudget.CAP_MB.toFloat()
            Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                Row(Modifier.fillMaxSize()) {
                    if (t.speechMb > 0) Box(Modifier.fillMaxHeight().weight(t.speechMb / scale).background(Accent))
                    if (t.cleanupMb > 0) Box(Modifier.fillMaxHeight().weight(t.cleanupMb / scale).background(Color(0xFF3FA796)))
                    val rest = (scale - t.modelsMb).coerceAtLeast(1f) / scale
                    Box(Modifier.fillMaxHeight().weight(rest))
                }
            }
            Text("Speech ${RamBudget.format(t.speechMb)} (${speech.name}) + cleanup ${RamBudget.format(t.cleanupMb)}" +
                "${cleanup?.let { " (${it.name})" } ?: ""} · budget ${RamBudget.format(RamBudget.BUDGET_MB)}, limit ${RamBudget.format(RamBudget.CAP_MB)}. " +
                "Trace in total ≈ ${RamBudget.format(t.totalMb)} including the app itself.", style = MaterialTheme.typography.bodySmall)
            if (t.level == RamBudget.Level.OVER_BUDGET) Text("Over budget (you allowed this).", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ModelCard(m: CatalogModel, dl: app.trace.models.DownloadProgress?, onUse: () -> Unit, onChanged: () -> Unit, onNeedNet: () -> Unit) {
    val ctx = LocalContext.current
    val installed = ModelStore.isInstalled(ctx, m)
    val bundled = ModelStore.isBundled(ctx, m)
    val inUse = if (m.kind == ModelKind.SPEECH) Settings.speechModel(ctx).id == m.id else Settings.cleanupModel(ctx)?.id == m.id
    val measured = Settings.measuredRam(ctx, m.id)
    var confirmDelete by remember { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (inUse) Text("IN USE", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                else if (m.recommended && app.trace.models.Compatibility.check(m, app.trace.models.DeviceProfile.get(ctx), installed).fit != app.trace.models.Fit.UNSUPPORTED)
                    Text("RECOMMENDED", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            }
            Text(m.summary, style = MaterialTheme.typography.bodyMedium)
            val fit = remember(m.id) { app.trace.models.Compatibility.check(m, app.trace.models.DeviceProfile.get(ctx), installed) }
            val req = app.trace.models.Compatibility.requirements(m)
            Text("${fit.fit.label}" + if (fit.reasons.isNotEmpty()) ": ${fit.reasons.joinToString("; ")}" else "",
                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                color = when (fit.fit) { app.trace.models.Fit.RECOMMENDED -> Accent; app.trace.models.Fit.MINIMUM -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.error })
            Text("Minimum ${req.minRamGb} GB RAM, ${req.minFastCores} fast cores" + (if (req.needsDotProd) ", ARMv8.2 dot product" else "") +
                " · Recommended ${req.recRamGb} GB, ${req.recFastCores} fast cores" + (if (req.recGhz > 0) " at ${req.recGhz} GHz+" else ""),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("RAM ${RamBudget.format(measured ?: m.ramMb)} ${if (measured != null) "(measured on this phone)" else "(estimate)"} · " +
                (if (bundled) "built in" else "download ${RamBudget.format((m.downloadBytes shr 20).toInt())}") + " · ${m.license}",
                style = MaterialTheme.typography.bodySmall)
            if (m.vettingNotes.isNotEmpty()) Text("Vetting: ${m.vettingNotes}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            val running = dl != null && (dl.state == DownloadState.RUNNING || dl.state == DownloadState.QUEUED)
            if (running) {
                LinearProgressIndicator(progress = { if (dl!!.total > 0) dl.bytes.toFloat() / dl.total else 0f }, modifier = Modifier.fillMaxWidth())
                Text("${dl!!.bytes shr 20} / ${dl.total shr 20} MB", style = MaterialTheme.typography.bodySmall)
            } else if (dl != null && dl.state == DownloadState.FAILED) {
                Text("Download failed: ${dl.message}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    running -> OutlinedButton(onClick = { Downloads.backend.cancel(ctx, m.id) }) { Text("Cancel") }
                    installed || bundled -> {
                        if (!inUse) Button(onClick = onUse) { Text("Use") }
                        if (installed && !bundled && !inUse) OutlinedButton(onClick = { confirmDelete = true }) { Text("Delete") }
                    }
                    Downloads.backend.available -> Button(onClick = {
                        if (!Settings.downloadsAllowed(ctx)) onNeedNet() else Downloads.backend.start(ctx, m.id)
                    }) { Text("Download") }
                    else -> Text("Import its files below to use it.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete ${m.name}?") },
        text = { Text("Frees ${RamBudget.format((ModelStore.installedBytes(ctx, m) shr 20).toInt())} of storage. You can download or import it again.") },
        confirmButton = { TextButton(onClick = { ModelStore.delete(ctx, m); confirmDelete = false; onChanged() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
}

/** "This phone": what Trace read about the hardware, and a one-tap speed test of the selected speech model. */
@Composable
private fun PhoneCard() {
    val ctx = LocalContext.current
    val d = remember { app.trace.models.DeviceProfile.get(ctx) }
    var result by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("This phone", fontWeight = FontWeight.SemiBold)
            Text(d.summary, style = MaterialTheme.typography.bodySmall)
            Text("Each model below says whether it's recommended for this phone, runs at minimum, or isn't supported. " +
                "Specs are only an estimate, so the speed test runs the real thing.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = !running, onClick = {
                running = true; result = "Testing ${DictationHost.modelName}…"
                val clip = app.trace.selftest.SelfCheck.loadClip(ctx)
                val audioMs = clip.size * 1000L / 16_000
                DictationHost.selfTest(clip) { _, decodeMs, err ->
                    running = false
                    result = if (err != null) "Couldn't test: $err" else
                        "${DictationHost.modelName}: ${decodeMs} ms for a ${audioMs / 1000.0}-second clip. " +
                            app.trace.models.Compatibility.speedVerdict(decodeMs, audioMs)
                }
            }) { Text(if (running) "Testing…" else "Test this phone's speed") }
            result?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
