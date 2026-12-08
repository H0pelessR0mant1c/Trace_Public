package app.trace.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.trace.service.DictationState

/** Hold longer than this and release = push-to-talk; shorter = tap toggle. */
const val HOLD_THRESHOLD_MS = 350L

/**
 * Tap to start, tap to stop. Or press and hold, release to stop.
 * Listening starts on touch-down in both cases so no speech is lost.
 */
@Composable
fun MicButton(state: DictationState, level: Float, onStart: () -> Unit, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val listening = state is DictationState.Listening
    val currentListening by rememberUpdatedState(listening)
    val color = when (state) {
        is DictationState.Listening -> Color(0xFFE5484D)
        is DictationState.Processing -> Color(0xFFF5A524)
        is DictationState.Ready -> Color(0xFF1F6FEB)
        else -> Color.Gray
    }
    val label = when (state) {
        is DictationState.Listening -> "Listening"
        is DictationState.Processing -> "…"
        is DictationState.Ready -> "Tap / hold"
        is DictationState.Loading -> "Loading"
        else -> "—"
    }
    val pulse = if (listening) 1f + (level * 6f).coerceAtMost(0.35f) else 1f
    Box(
        modifier
            .size(120.dp)
            .scale(pulse)
            .background(color, CircleShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val wasListening = currentListening
                    if (!wasListening) onStart()
                    val up = waitForUpOrCancellation()
                    val held = (up?.uptimeMillis ?: down.uptimeMillis) - down.uptimeMillis
                    when {
                        wasListening -> onStop()
                        up == null -> onStop()
                        held >= HOLD_THRESHOLD_MS -> onStop()
                        else -> Unit // tap: keep listening until the next tap
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = 16.sp)
    }
}
