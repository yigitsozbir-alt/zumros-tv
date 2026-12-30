package tv.zumros.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosType

/**
 * One action of a dialog or one setting: its name at the left and, for a setting, its [value]
 * at the right with the mark that OK changes it. The whole row is the target.
 */
@Composable
fun ActionRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    @DrawableRes icon: Int? = null,
    focusable: Boolean = true,
    minHeight: Dp = ZumrosDimens.ActionRowHeight,
    contentColor: Color = ZumrosColors.TextPrimary,
    style: TextStyle = ZumrosType.Label,
) {
    FocusCard(
        onClick = onClick,
        focusable = focusable,
        container = ZumrosColors.SurfaceRaised,
        contentColor = contentColor,
        focusedContentColor = contentColor,
        modifier = modifier.fillMaxWidth(),
    ) {
        // As tall as its text needs, never shorter than a row: a long label may take two lines.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .padding(horizontal = ZumrosDimens.SpaceL, vertical = ZumrosDimens.SpaceS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) ZumrosIcon(icon, Modifier.padding(end = ZumrosDimens.SpaceS))
            Text(
                text = text,
                style = style,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (value != null) {
                Text(
                    text = value,
                    style = ZumrosType.Label,
                    color = ZumrosColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = ZumrosDimens.SpaceM),
                )
                ZumrosIcon(
                    R.drawable.ic_chevron_right,
                    size = ZumrosDimens.IconSizeSmall,
                    tint = ZumrosColors.TextSecondary,
                    modifier = Modifier.padding(start = ZumrosDimens.SpaceS),
                )
            }
        }
    }
}

/** A fact that only informs: a name and what is known, with nothing to press. */
@Composable
fun FactRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth().padding(vertical = ZumrosDimens.SpaceXs)) {
        Text(
            text = label,
            style = ZumrosType.Body,
            color = ZumrosColors.TextSecondary,
            modifier = Modifier.width(ZumrosDimens.FactLabelWidth).padding(end = ZumrosDimens.SpaceM),
        )
        Text(text = value, style = ZumrosType.Body, color = ZumrosColors.TextPrimary, modifier = Modifier.weight(1f))
    }
}
