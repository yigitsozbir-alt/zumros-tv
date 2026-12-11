package tv.zumros.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes

/**
 * What every row, key and card is built on. Focus shows the same way everywhere: the rose-gold
 * border and a lighter fill. OK clicks and a held OK long-clicks; on a touch screen a tap and
 * a long press do, and the press shows as focus would. While not [focusable] it takes neither
 * focus nor touches.
 */
@Composable
fun FocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    focusable: Boolean = true,
    container: Color = ZumrosColors.Card,
    focusedContainer: Color = ZumrosColors.SurfaceFocused,
    contentColor: Color = ZumrosColors.TextPrimary,
    focusedContentColor: Color = ZumrosColors.TextPrimary,
    shape: Shape = ZumrosShapes.Card,
    focusedScale: Float = ZumrosMotion.FOCUSED_SCALE,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    content: @Composable BoxScope.() -> Unit,
) {
    val focusShown = focusShown()
    val accentBorder = Border(BorderStroke(ZumrosDimens.FocusBorder, ZumrosColors.Accent), shape = shape)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        interactionSource = interactionSource,
        modifier = modifier
            .tapToClick(interactionSource, enabled = focusable, onLongClick = onLongClick, onClick = onClick)
            .focusProperties { canFocus = focusable },
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = contentColor,
            focusedContainerColor = if (focusShown) focusedContainer else container,
            focusedContentColor = if (focusShown) focusedContentColor else contentColor,
            pressedContainerColor = focusedContainer,
            pressedContentColor = focusedContentColor,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = if (focusShown) accentBorder else Border.None,
            pressedBorder = accentBorder,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = if (focusShown) focusedScale else 1f),
        content = content,
    )
}
