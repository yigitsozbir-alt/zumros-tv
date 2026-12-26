package tv.zumros.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.tv.material3.Text
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosType

/**
 * A labelled on/off choice, the whole row one large target for the remote or a finger. Focus is
 * the rose-gold border, as everywhere; the box's fill says whether it is on.
 */
@Composable
fun ZumrosCheckbox(
    text: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    FocusCard(
        onClick = onToggle,
        modifier = modifier.semantics {
            role = Role.Checkbox
            toggleableState = ToggleableState(checked)
        },
        enabled = enabled,
        container = ZumrosColors.Transparent,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceM, vertical = ZumrosDimens.SpaceS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        ) {
            CheckMark(checked)
            Text(text = text, style = ZumrosType.Label)
        }
    }
}

@Composable
private fun CheckMark(checked: Boolean) {
    val fill = ZumrosColors.Accent
    val mark = ZumrosColors.OnAccent
    val frame = ZumrosColors.TextSecondary
    Canvas(Modifier.size(ZumrosDimens.CheckboxSize)) {
        val corner = CornerRadius(ZumrosDimens.SpaceXs.toPx())
        if (checked) {
            drawRoundRect(fill, cornerRadius = corner)
            val tick = Path().apply {
                moveTo(size.width * TICK_START_X, size.height * TICK_START_Y)
                lineTo(size.width * TICK_BOTTOM_X, size.height * TICK_BOTTOM_Y)
                lineTo(size.width * TICK_END_X, size.height * TICK_END_Y)
            }
            drawPath(
                tick,
                mark,
                style = Stroke(width = ZumrosDimens.CheckmarkStroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        } else {
            val stroke = ZumrosDimens.FocusBorder.toPx()
            drawRoundRect(
                frame,
                topLeft = Offset(stroke / 2, stroke / 2),
                size = size.copy(width = size.width - stroke, height = size.height - stroke),
                cornerRadius = corner,
                style = Stroke(width = stroke),
            )
        }
    }
}

private const val TICK_START_X = 0.24f
private const val TICK_START_Y = 0.52f
private const val TICK_BOTTOM_X = 0.43f
private const val TICK_BOTTOM_Y = 0.70f
private const val TICK_END_X = 0.77f
private const val TICK_END_Y = 0.32f
