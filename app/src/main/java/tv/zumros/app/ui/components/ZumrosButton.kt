package tv.zumros.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes

/**
 * The only button style. A primary button fills with the accent when focused; others get the
 * accent border. While [loading] it keeps its place and focus, shows progress beside its text,
 * and ignores presses.
 */
@Composable
fun ZumrosButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val click: () -> Unit = { if (!loading) onClick() }
    val focusedBorder = Border(BorderStroke(ZumrosDimens.FocusBorder, ZumrosColors.Accent), shape = ZumrosShapes.Panel)
    val interactionSource = remember { MutableInteractionSource() }
    Button(
        onClick = click,
        modifier = modifier.tapToClick(interactionSource, enabled, onClick = click),
        enabled = enabled,
        interactionSource = interactionSource,
        shape = ButtonDefaults.shape(shape = ZumrosShapes.Panel),
        colors = ButtonDefaults.colors(
            containerColor = ZumrosColors.SurfaceRaised,
            contentColor = ZumrosColors.TextPrimary,
            focusedContainerColor = if (primary) ZumrosColors.Accent else ZumrosColors.SurfaceRaised,
            focusedContentColor = if (primary) ZumrosColors.OnAccent else ZumrosColors.TextPrimary,
            pressedContainerColor = if (primary) ZumrosColors.Accent else ZumrosColors.SurfaceRaised,
            pressedContentColor = if (primary) ZumrosColors.OnAccent else ZumrosColors.TextPrimary,
            disabledContainerColor = ZumrosColors.Surface,
            disabledContentColor = ZumrosColors.TextSecondary,
        ),
        border = ButtonDefaults.border(focusedBorder = focusedBorder, pressedBorder = focusedBorder),
        scale = ButtonDefaults.scale(focusedScale = ZumrosMotion.FOCUSED_SCALE),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        ) {
            if (loading) {
                LoadingIndicator(
                    size = ZumrosDimens.ProgressSizeSmall,
                    strokeWidth = ZumrosDimens.ProgressStrokeSmall,
                    color = LocalContentColor.current,
                    modifier = Modifier.testTag(TAG_BUTTON_LOADING),
                )
            }
            Text(text = text, style = MaterialTheme.typography.titleMedium)
        }
    }
}

const val TAG_BUTTON_LOADING = "button-loading"
