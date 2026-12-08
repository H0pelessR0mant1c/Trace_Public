package app.trace.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Text-only tabs where the selected one sits in a filled pill that slides
 * between tabs (the LG-camera / Ampify style the user asked for).
 */
@Composable
fun PillTabs(
    items: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp,
    fontSize: Int = 16,
) {
    val colors = LocalPillColors.current
    val density = LocalDensity.current
    val bounds = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }  // index -> (x, width) in px
    val target = bounds[selected]
    val x by animateDpAsState(with(density) { (target?.first ?: 0f).toDp() }, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), label = "pillX")
    val w by animateDpAsState(with(density) { (target?.second ?: 0f).toDp() }, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), label = "pillW")
    Box(modifier.fillMaxWidth().height(height), contentAlignment = Alignment.CenterStart) {
        if (target != null) {
            Box(Modifier.offset(x = x).width(w).height(height).background(colors.pill, RoundedCornerShape(50)))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, label ->
                val isSel = i == selected
                Box(
                    Modifier
                        .weight(1f)
                        .height(height)
                        .onGloballyPositioned { c -> bounds[i] = c.positionInParent().x to c.size.width.toFloat() }
                        .semantics { role = Role.Tab; this.selected = isSel }
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (isSel) colors.onPill else colors.idle,
                        fontWeight = FontWeight.Bold,
                        fontSize = fontSize.sp,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
            }
        }
    }
}
