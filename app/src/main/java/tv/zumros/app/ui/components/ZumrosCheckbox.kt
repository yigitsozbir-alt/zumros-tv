package tv.zumros.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes

/**
 * A labelled on/off choice, the whole row one large target for the remote or a finger. Focus is
 * the turquoise border, as everywhere; the box's fill says whether it is on.
 */
@Composable
fun ZumrosCheckbox(
    text: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onToggle,
        enabled = enabled,
        modifier = modifier
            .semantics {
                role = Role.Checkbox
                toggleableState = ToggleableState(checked)
            }
            .tapToClick(interactionSource, enabled, onClick = onToggle),
        interactionSource = interactionSource,
        shape = ClickableSurfaceDefaults.shape(shape = ZumrosShapes.Panel),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = ZumrosColors.Transparent,
            contentColor = ZumrosColors.TextPrimary,
            focusedContainerColor = ZumrosColors.SurfaceRaised,
            focusedContentColor = ZumrosColors.TextPrimary,
            pressedContainerColor = ZumrosColors.SurfaceRaised,
            pressedContentColor = ZumrosColors.TextPrimary,
            disabledContainerColor = ZumrosColors.Transparent,
            disabledContentColor = ZumrosColors.TextSecondary,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(ZumrosDimens.FocusBorder, ZumrosColors.Accent), shape = ZumrosShapes.Panel),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = ZumrosMotion.FOCUSED_SCALE),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceM, vertical = ZumrosDimens.SpaceS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        ) {
            CheckMark(checked)
            Text(text = text, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun CheckMark(checked: Boolean) {
    Canvas(Modifier.size(ZumrosDimens.CheckboxSize)) {
        val corner = CornerRadius(ZumrosDimens.SpaceXs.toPx())
        if (checked) {
            drawRoundRect(ZumrosColors.Accent, cornerRadius = corner)
            val tick = Path().apply {
                moveTo(size.width * TICK_START_X, size.height * TICK_START_Y)
                lineTo(size.width * TICK_BOTTOM_X, size.height * TICK_BOTTOM_Y)
                lineTo(size.width * TICK_END_X, size.height * TICK_END_Y)
            }
            drawPath(
                tick,
                ZumrosColors.OnAccent,
                style = Stroke(width = ZumrosDimens.CheckmarkStroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        } else {
            val stroke = ZumrosDimens.FocusBorder.toPx()
            drawRoundRect(
                ZumrosColors.TextSecondary,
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
