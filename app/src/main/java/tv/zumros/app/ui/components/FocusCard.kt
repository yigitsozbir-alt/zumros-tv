package tv.zumros.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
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
 * What every row, key, button and card is built on. Focus shows the same way everywhere: the
 * rose-gold border and a lighter fill. OK clicks and a held OK long-clicks; on a touch screen
 * a tap and a long press do, and the press shows as focus would. While not [focusable] it
 * takes neither focus nor touches. While not [enabled] it does nothing when pressed and still
 * shows the focus it holds, so focus is never lost from sight.
 */
@Composable
fun FocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    focusable: Boolean = true,
    enabled: Boolean = true,
    container: Color = ZumrosColors.Card,
    focusedContainer: Color = ZumrosColors.SurfaceFocused,
    contentColor: Color = ZumrosColors.TextPrimary,
    focusedContentColor: Color = ZumrosColors.TextPrimary,
    disabledContainer: Color = container,
    disabledContentColor: Color = ZumrosColors.TextSecondary,
    border: Border = Border.None,
    shape: Shape = ZumrosShapes.Card,
    focusedScale: Float = ZumrosMotion.FOCUSED_SCALE,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focusShown = focusShown()
    // tv-material's surface draws focus from its interaction source, which it starts to collect
    // a moment after it is composed. Focus that is already there by then, as on the first row
    // of a dialog's next step, would never be drawn. The focus system reports at once, so while
    // it says focused the surface's look at rest is the focused look.
    var focused by remember { mutableStateOf(false) }
    val lit = focused && focusShown
    val focusBorder = Border(BorderStroke(ZumrosDimens.FocusBorder, ZumrosColors.Accent), shape = shape)
    val restBorder = if (lit) focusBorder else border
    val focusedBorder = if (focusShown) focusBorder else border
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .tapToClick(interactionSource, enabled = enabled && focusable, onLongClick = onLongClick, onClick = onClick)
            .focusProperties { canFocus = focusable },
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (lit) focusedContainer else container,
            contentColor = if (lit) focusedContentColor else contentColor,
            focusedContainerColor = if (focusShown) focusedContainer else container,
            focusedContentColor = if (focusShown) focusedContentColor else contentColor,
            pressedContainerColor = focusedContainer,
            pressedContentColor = focusedContentColor,
            disabledContainerColor = disabledContainer,
            disabledContentColor = disabledContentColor,
        ),
        border = ClickableSurfaceDefaults.border(
            border = restBorder,
            focusedBorder = focusedBorder,
            pressedBorder = focusBorder,
            disabledBorder = restBorder,
            focusedDisabledBorder = focusedBorder,
        ),
        scale = ClickableSurfaceDefaults.scale(
            scale = if (lit) focusedScale else 1f,
            focusedScale = if (focusShown) focusedScale else 1f,
            pressedScale = 1f,
            disabledScale = 1f,
            focusedDisabledScale = 1f,
        ),
        content = content,
    )
}
