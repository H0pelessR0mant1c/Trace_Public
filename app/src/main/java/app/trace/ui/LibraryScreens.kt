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

// ------------------------------------------------------------------ history

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryScreen() {
    val ctx = LocalContext.current
    val data = rememberTraceData() ?: run { Opening(); return }
    val items by data.dao.history().collectAsStateWithLifecycle(emptyList())
    var menuFor by remember { mutableStateOf<HistoryEntry?>(null) }
    var addWordFrom by remember { mutableStateOf<HistoryEntry?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("History", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { confirmClear = true }, enabled = items.isNotEmpty()) { Text("Clear all") }
        }
        Text("Your last 50 dictations, kept only on this phone. Tap to copy · long-press for more.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        if (items.isEmpty()) Text("Nothing yet.", Modifier.padding(top = 24.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.id }) { h ->
                OutlinedCard(Modifier.fillMaxWidth().combinedClickable(
                    onClick = { copy(ctx, h.text) }, onLongClick = { menuFor = h },
                )) {
                    Column(Modifier.padding(12.dp)) {
                        Text(h.text, style = MaterialTheme.typography.bodyLarge)
                        Text(DateUtils.getRelativeTimeSpanString(h.timestamp).toString(), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
    menuFor?.let { h ->
        AlertDialog(onDismissRequest = { menuFor = null }, title = { Text("Dictation") },
            text = { Text(h.text, maxLines = 4) },
            confirmButton = { TextButton(onClick = { addWordFrom = h; menuFor = null }) { Text("Add a word to dictionary") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { copy(ctx, h.text); menuFor = null }) { Text("Copy") }
                    TextButton(onClick = { data.launch { deleteHistory(h.id) }; menuFor = null }) { Text("Delete") }
                }
            })
    }
    addWordFrom?.let { h ->
        val words = remember(h) { h.text.split(Regex("[^\\p{L}\\p{N}'-]+")).filter { it.length > 1 }.distinct() }
        var picked by remember { mutableStateOf<String?>(null) }
        if (picked == null) {
            AlertDialog(onDismissRequest = { addWordFrom = null }, title = { Text("Which word was wrong?") },
                text = {
                    LazyColumn { items(words) { w -> TextButton(onClick = { picked = w }) { Text(w) } } }
                }, confirmButton = { TextButton(onClick = { addWordFrom = null }) { Text("Cancel") } })
        } else {
            DictEditDialog(DictEntry(word = "", soundsLike = picked!!), onDismiss = { addWordFrom = null }) { e ->
                data.launch { insert(e) }; addWordFrom = null
            }
        }
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("Clear all history?") },
        text = { Text("Deletes every saved dictation from this phone.") },
        confirmButton = { TextButton(onClick = { data.launch { clearHistory() }; confirmClear = false }) { Text("Clear all") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } })
}

private fun copy(ctx: android.content.Context, text: String) =
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Trace", text))

// ------------------------------------------------------------------ dictionary

@Composable
fun DictionaryScreen() {
    val ctx = LocalContext.current
    val data = rememberTraceData() ?: run { Opening(); return }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val words by data.dao.dictionary().collectAsStateWithLifecycle(emptyList())
    val snippets by data.dao.snippets().collectAsStateWithLifecycle(emptyList())
    var editWord by remember { mutableStateOf<DictEntry?>(null) }
    var editSnippet by remember { mutableStateOf<Snippet?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("Dictionary", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 12.dp))
        PillTabs(listOf("Words", "Snippets", "Memory"), tab, { tab = it }, height = 38.dp, fontSize = 15)
        Spacer(Modifier.height(8.dp))
        if (tab == 0) {
            Text("Names, jargon and anything Trace gets wrong. Trace listens for these words and fixes sound-alikes. " +
                "For short words (like Rae), fill in “Sounds like” (e.g. Ray): short words share sounds with many everyday words, so Trace only swaps them when you say so.",
                style = MaterialTheme.typography.bodySmall)
            Button(onClick = { editWord = DictEntry(word = "") }, Modifier.padding(vertical = 8.dp)) { Text("Add word") }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(words, key = { it.id }) { w ->
                    OutlinedCard(onClick = { editWord = w }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(w.word, fontWeight = FontWeight.SemiBold)
                            val extra = listOfNotNull(w.soundsLike.takeIf { it.isNotBlank() }?.let { "sounds like: $it" },
                                w.replacement.takeIf { it.isNotBlank() }?.let { "→ $it" }).joinToString(" · ")
                            if (extra.isNotEmpty()) Text(extra, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } else if (tab == 2) {
            MemoryTab(words)
        } else {
            Text("Say the trigger phrase and Trace types the full text — e.g. “my email” → your address.", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { editSnippet = Snippet(trigger = "", expansion = "") }, Modifier.padding(vertical = 8.dp)) { Text("Add snippet") }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(snippets, key = { it.id }) { s ->
                    OutlinedCard(onClick = { editSnippet = s }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text("“${s.trigger}”", fontWeight = FontWeight.SemiBold)
                            Text(s.expansion, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
    editWord?.let { w ->
        DictEditDialog(w, onDismiss = { editWord = null },
            onDelete = if (w.id != 0L) ({ data.launch { delete(w) }; editWord = null }) else null) { e ->
            data.launch { if (e.id == 0L) insert(e) else update(e) }; editWord = null
        }
    }
    editSnippet?.let { s ->
        var trig by remember(s) { mutableStateOf(s.trigger) }
        var exp by remember(s) { mutableStateOf(s.expansion) }
        AlertDialog(onDismissRequest = { editSnippet = null }, title = { Text(if (s.id == 0L) "New snippet" else "Edit snippet") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(trig, { trig = it }, label = { Text("When I say") }, singleLine = true)
                    OutlinedTextField(exp, { exp = it }, label = { Text("Type this") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(enabled = trig.isNotBlank() && exp.isNotBlank(), onClick = {
                    val n = s.copy(trigger = trig.trim(), expansion = exp)
                    data.launch { if (n.id == 0L) insert(n) else update(n) }; editSnippet = null
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    if (s.id != 0L) TextButton(onClick = { data.launch { delete(s) }; editSnippet = null }) { Text("Delete") }
                    TextButton(onClick = { editSnippet = null }) { Text("Cancel") }
                }
            })
    }
}

@Composable
private fun DictEditDialog(e: DictEntry, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null, onSave: (DictEntry) -> Unit) {
    var word by remember(e) { mutableStateOf(e.word) }
    var sounds by remember(e) { mutableStateOf(e.soundsLike) }
    var repl by remember(e) { mutableStateOf(e.replacement) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (e.id == 0L) "Add word" else "Edit word") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(word, { word = it }, label = { Text("Correct spelling") }, singleLine = true)
                OutlinedTextField(sounds, { sounds = it }, label = { Text("Sounds like (optional, comma-separated)") }, singleLine = true)
                OutlinedTextField(repl, { repl = it }, label = { Text("Replace with (optional)") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(enabled = word.isNotBlank(), onClick = { onSave(e.copy(word = word.trim(), soundsLike = sounds.trim(), replacement = repl.trim())) }) { Text("Save") } },
        dismissButton = {
            Row {
                onDelete?.let { TextButton(onClick = it) { Text("Delete") } }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        })
}

/**
 * Memory: notes about you that help with names, spelling and pronouns (used only when they mention a
 * word you dictated), the fixes Trace learned, and names it suggests remembering. Encrypted, on this phone.
 */
@Composable
private fun MemoryTab(words: List<DictEntry>) {
    val ctx = LocalContext.current
    val data = rememberTraceData() ?: run { Opening(); return }
    val notes by data.dao.memory().collectAsStateWithLifecycle(emptyList())
    var edit by remember { mutableStateOf<app.trace.data.MemoryNote?>(null) }
    var suggestions by remember { mutableStateOf(nameSuggestions(ctx, notes, words)) }
    val learned = words.filter { it.source != "you" }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Text("Short notes about you and the people you write to, e.g. “Rae is my coworker (she/her)”. " +
                "Names here are spelled right in your dictations, and notes help the cleanup model with pronouns. " +
                "Nothing here is added to what you say, and it never leaves this phone." +
                if (!app.trace.Settings.memoryEnabled(ctx)) "\n\nMemory is turned off (Settings → Privacy)." else "",
                style = MaterialTheme.typography.bodySmall)
            Button(onClick = { edit = app.trace.data.MemoryNote(text = "") }, Modifier.padding(vertical = 8.dp)) { Text("Add note") }
        }
        items(notes, key = { "n${it.id}" }) { n ->
            OutlinedCard(onClick = { edit = n }, modifier = Modifier.fillMaxWidth()) {
                Text(n.text, Modifier.padding(12.dp))
            }
        }
        if (suggestions.isNotEmpty()) {
            item { Text("Suggestions", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp)) }
            items(suggestions, key = { "s$it" }) { (name, count) ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Remember $name?", fontWeight = FontWeight.SemiBold)
                            Text("Came up $count times on screen and in your dictations.", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = {
                            app.trace.security.SecureStore.putLong(ctx, "name|$name", -1000)
                            suggestions = suggestions.filter { it.first != name }
                        }) { Text("No") }
                        TextButton(onClick = {
                            data.launch { insert(app.trace.data.MemoryNote(text = name)) }
                            app.trace.security.SecureStore.putLong(ctx, "name|$name", -1000)
                            suggestions = suggestions.filter { it.first != name }
                        }) { Text("Yes") }
                    }
                }
            }
        }
        if (learned.isNotEmpty()) {
            item { Text("Learned fixes", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp)) }
            items(learned, key = { "l${it.id}" }) { w ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${w.soundsLike.ifBlank { "?" }} → ${w.word}", fontWeight = FontWeight.SemiBold)
                            Text(when (w.source) { "fix" -> "From a correction you typed"; "panel" -> "From the Fix panel"; "auto" -> "You fixed it twice"; else -> w.source },
                                style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { data.launch { delete(w) } }) { Text("Remove") }
                    }
                }
            }
        }
    }
    edit?.let { n ->
        var text by remember(n.id) { mutableStateOf(n.text) }
        AlertDialog(onDismissRequest = { edit = null },
            title = { Text(if (n.id == 0L) "Add note" else "Edit note") },
            text = { OutlinedTextField(text, { text = it.take(200) }, placeholder = { Text("Rae is my coworker (she/her)") }) },
            confirmButton = { TextButton(onClick = {
                val t = text.trim()
                if (t.isNotEmpty()) data.launch { if (n.id == 0L) insert(n.copy(text = t)) else update(n.copy(text = t)) }
                edit = null
            }) { Text("Save") } },
            dismissButton = { Row {
                if (n.id != 0L) TextButton(onClick = { data.launch { delete(n) }; edit = null }) { Text("Delete") }
                TextButton(onClick = { edit = null }) { Text("Cancel") }
            } },
        )
    }
}

private fun nameSuggestions(c: android.content.Context, notes: List<app.trace.data.MemoryNote>, words: List<DictEntry>): List<Pair<String, Long>> {
    val known = (notes.flatMap { app.trace.data.NameFixer.namesInNotes(listOf(it.text)) } + words.map { it.word }).map { it.lowercase() }.toSet()
    return app.trace.security.SecureStore.keysWithPrefix(c, "name|").mapNotNull { k ->
        val name = k.removePrefix("name|"); val n = app.trace.security.SecureStore.getLong(c, k)
        if (n >= 3 && name.lowercase() !in known) name to n else null
    }.sortedByDescending { it.second }.take(5)
}
