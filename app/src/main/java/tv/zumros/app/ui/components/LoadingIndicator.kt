package tv.zumros.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion

private const val FULL_TURN = 360f
private const val ARC_SWEEP = 270f

/** The rotation is read in the graphics layer, so it redraws without recomposing. */
@Composable
fun LoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = ZumrosDimens.ProgressSize,
    strokeWidth: Dp = ZumrosDimens.ProgressStroke,
    color: Color = ZumrosColors.Accent,
) {
    val transition = rememberInfiniteTransition(label = "loading")
    val rotation = transition.animateFloat(
        initialValue = 0f,
        targetValue = FULL_TURN,
        animationSpec = infiniteRepeatable(tween(ZumrosMotion.PROGRESS_ROTATION_MS, easing = LinearEasing)),
        label = "rotation",
    )
    Canvas(modifier.size(size).graphicsLayer { rotationZ = rotation.value }) {
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = ARC_SWEEP,
            useCenter = false,
            style = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round),
        )
    }
}
