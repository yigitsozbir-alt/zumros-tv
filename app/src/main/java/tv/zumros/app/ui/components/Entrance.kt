package tv.zumros.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tv.zumros.app.ui.theme.ZumrosMotion

/**
 * How a panel arrives over the video: it fades in while sliding the last few dp into place,
 * once, when it enters the composition. It leaves at once. The values are read in the draw
 * phase only, so an arrival recomposes and lays out nothing.
 */
@Composable
fun Modifier.enterFrom(
    offsetX: Dp = 0.dp,
    offsetY: Dp = 0.dp,
    durationMs: Int = ZumrosMotion.PANEL_ENTER_MS,
): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(durationMs, easing = ZumrosMotion.EnterEasing))
    }
    return graphicsLayer {
        val remaining = 1f - progress.value
        alpha = progress.value
        translationX = offsetX.toPx() * remaining
        translationY = offsetY.toPx() * remaining
    }
}
