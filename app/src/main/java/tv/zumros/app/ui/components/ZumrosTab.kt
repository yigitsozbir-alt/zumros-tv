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
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes

/** Selection is shown by fill and text colour; focus keeps the turquoise border, so the two never look alike. */
@Composable
fun ZumrosTab(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        modifier = modifier
            .semantics { this.selected = selected }
            .tapToClick(interactionSource, onClick = onClick),
        interactionSource = interactionSource,
        shape = ClickableSurfaceDefaults.shape(shape = ZumrosShapes.Panel),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) ZumrosColors.SurfaceRaised else ZumrosColors.Transparent,
            contentColor = if (selected) ZumrosColors.TextPrimary else ZumrosColors.TextSecondary,
            focusedContainerColor = ZumrosColors.SurfaceRaised,
            focusedContentColor = ZumrosColors.TextPrimary,
            pressedContainerColor = ZumrosColors.SurfaceRaised,
            pressedContentColor = ZumrosColors.TextPrimary,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(ZumrosDimens.FocusBorder, ZumrosColors.Accent), shape = ZumrosShapes.Panel),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = ZumrosMotion.FOCUSED_SCALE),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceM, vertical = ZumrosDimens.SpaceS),
        )
    }
}
