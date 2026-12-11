package tv.zumros.app.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.tv.material3.Text
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosType

/** The chosen tab is filled and named in rose gold; focus keeps the border, so the two never look alike. */
@Composable
fun ZumrosTab(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FocusCard(
        onClick = onClick,
        modifier = modifier.semantics { this.selected = selected },
        container = if (selected) ZumrosColors.SurfaceRaised else ZumrosColors.Transparent,
        contentColor = if (selected) ZumrosColors.Accent else ZumrosColors.TextSecondary,
    ) {
        Text(
            text = text,
            style = ZumrosType.Label,
            modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceM, vertical = ZumrosDimens.SpaceS),
        )
    }
}
