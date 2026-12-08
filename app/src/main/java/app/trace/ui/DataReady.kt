package app.trace.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.trace.data.TraceData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The data layer without blocking the UI: null until the encrypted database is open. 0.3 opened it on
 * the main thread from Home, which froze the first frame (an "isn't responding" on slow phones).
 */
@Composable
fun rememberTraceData(): TraceData? {
    val ctx = LocalContext.current
    val data by TraceData.ready.collectAsState()
    LaunchedEffect(Unit) { if (data == null) withContext(Dispatchers.IO) { TraceData.get(ctx) } }
    return data
}

@Composable
fun Opening() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
