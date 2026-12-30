package tv.zumros.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens

/**
 * How much of a task is done, [fraction] from 0 to 1: rose gold over a dark track, with round
 * ends. It moves in steps as the task reports, with no animation of its own.
 */
@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    val done = fraction.coerceIn(0f, 1f)
    val track = ZumrosColors.SurfaceRaised
    val bar = ZumrosColors.Accent
    Canvas(
        modifier
            .height(ZumrosDimens.ProgressBarHeight)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(done, 0f..1f) },
    ) {
        val ends = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = ends)
        if (done > 0f) {
            // Never narrower than its own height, so the smallest step still reads as a round end.
            val width = (size.width * done).coerceAtLeast(size.height)
            drawRoundRect(bar, size = Size(width, size.height), cornerRadius = ends)
        }
    }
}
