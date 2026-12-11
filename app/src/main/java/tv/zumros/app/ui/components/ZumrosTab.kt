package tv.zumros.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType

/** The chosen tab is filled and named in rose gold; focus keeps the border, so the two never look alike. */
@Composable
fun ZumrosTab(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interactionSource = remember { MutableInteractionSource() }
    val focusShown = focusShown()
    val restContainer = if (selected) ZumrosColors.SurfaceRaised else ZumrosColors.Transparent
    val restContent = if (selected) ZumrosColors.Accent else ZumrosColors.TextSecondary
    val accentBorder = Border(BorderStroke(ZumrosDimens.FocusBorder, ZumrosColors.Accent), shape = ZumrosShapes.Card)
    Surface(
        onClick = onClick,
        modifier = modifier
            .semantics { this.selected = selected }
            .tapToClick(interactionSource, onClick = onClick),
        interactionSource = interactionSource,
        shape = ClickableSurfaceDefaults.shape(shape = ZumrosShapes.Card),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = restContainer,
            contentColor = restContent,
            focusedContainerColor = if (focusShown) ZumrosColors.SurfaceFocused else restContainer,
            focusedContentColor = if (focusShown) ZumrosColors.TextPrimary else restContent,
            pressedContainerColor = ZumrosColors.SurfaceFocused,
            pressedContentColor = ZumrosColors.TextPrimary,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = if (focusShown) accentBorder else Border.None,
            pressedBorder = accentBorder,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = if (focusShown) ZumrosMotion.FOCUSED_SCALE else 1f),
    ) {
        Text(
            text = text,
            style = ZumrosType.Label,
            modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceM, vertical = ZumrosDimens.SpaceS),
        )
    }
}
