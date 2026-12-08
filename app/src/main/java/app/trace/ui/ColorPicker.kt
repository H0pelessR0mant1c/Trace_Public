package app.trace.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Presets, a hue / vividness / brightness picker and a hex field. [onPick] is called when a colour is
 * chosen (on release for the sliders, so the app doesn't re-theme on every frame of a drag).
 */
@Composable
fun ColorPicker(seed: Int, onPick: (Int) -> Unit, showPreview: Boolean = true) {
    val hsv = remember(seed) { FloatArray(3).also { android.graphics.Color.colorToHSV(seed, it) } }
    var hue by remember(seed) { mutableFloatStateOf(hsv[0]) }
    var sat by remember(seed) { mutableFloatStateOf(hsv[1]) }
    var value by remember(seed) { mutableFloatStateOf(hsv[2]) }
    val live = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))
    var hex by remember(seed) { mutableStateOf("#%06X".format(seed and 0xFFFFFF)) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Palette.presets.forEach { (name, c) ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onPick(c) }) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(Color(Palette.tone(c, 40)))
                        .border(if ((seed and 0xFFFFFF) == (c and 0xFFFFFF)) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape))
                    Text(name, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
        Text("Custom", style = MaterialTheme.typography.labelLarge)
        // Hue: a rainbow track behind the slider.
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(
            Brush.horizontalGradient((0..6).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f, 0.8f, 0.9f))) })))
        Slider(hue, { hue = it }, valueRange = 0f..359f, onValueChangeFinished = { onPick(live) })
        Text("Vividness", style = MaterialTheme.typography.bodySmall)
        Slider(sat, { sat = it }, valueRange = 0f..1f, onValueChangeFinished = { onPick(live) })
        Text("Brightness", style = MaterialTheme.typography.bodySmall)
        Slider(value, { value = it }, valueRange = 0.15f..1f, onValueChangeFinished = { onPick(live) })
        OutlinedTextField(hex, { t ->
            hex = t
            Palette.parseHex(t)?.let(onPick)
        }, label = { Text("Hex (e.g. #2F5DA8)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        ColorInfo(live)
        if (showPreview) ThemePreview(live)
    }
}

/** Name and codes for a colour, and whether Trace shows it a shade deeper to keep text readable. */
@Composable
fun ColorInfo(argb: Int) {
    val d = Palette.describe(argb)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(argb)))
        Column {
            Text("Closest name: ${d.name}", fontWeight = FontWeight.SemiBold)
            Text("${d.hex} · RGB ${d.rgb} · HSL ${d.hsl}", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (Palette.adjusted(argb)) Text("Shown a shade deeper where text sits on it, so it stays readable.",
        style = MaterialTheme.typography.bodySmall)
    Text("Pantone codes aren't available (Pantone's library is licensed). If you have a Pantone colour, type its hex value.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A small mock of Trace in the generated palette, light and dark. */
@Composable
fun ThemePreview(seed: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(false, true).forEach { dark ->
            val s = Palette.composeScheme(seed, dark)
            OutlinedCard(Modifier.weight(1f), border = BorderStroke(1.dp, s.outlineVariant)) {
                Column(Modifier.background(s.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (dark) "Dark" else "Light", color = s.onSurface, fontWeight = FontWeight.Bold)
                    Box(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(14.dp)).background(s.surfaceContainerHigh)) {
                        Box(Modifier.width(64.dp).height(28.dp).clip(RoundedCornerShape(14.dp)).background(s.secondaryContainer),
                            contentAlignment = Alignment.Center) { Text("Home", color = s.onSecondaryContainer, fontSize = 12.sp) }
                    }
                    Box(Modifier.clip(RoundedCornerShape(16.dp)).background(s.primary).padding(horizontal = 14.dp, vertical = 6.dp)) {
                        Text("Button", color = s.onPrimary, fontSize = 13.sp)
                    }
                    Box(Modifier.size(34.dp).clip(CircleShape).background(Color(Palette.tone(seed, 40))), contentAlignment = Alignment.Center) {
                        Text("🎙", fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

