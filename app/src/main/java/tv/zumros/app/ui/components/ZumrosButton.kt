package tv.zumros.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.tv.material3.Border
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType

/**
 * The only button style. At rest a button is dark with a thin rose-gold outline. Focused, a
 * [primary] button fills with rose gold, the one large accent fill on a screen; any other gets
 * the focus border and the lighter fill. A touch screen has no focus to show, so there the
 * primary button is filled at rest. While [loading] it keeps its place and focus, shows
 * progress beside its text, and ignores presses. A [large] button is the one action of a screen
 * that waits for it.
 *
 * It is built on [FocusCard], not on tv-material's button: that one keeps its text at the left
 * of a button made wider than its text.
 */
@Composable
fun ZumrosButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
    large: Boolean = false,
) {
    val filledAtRest = primary && LocalScreenLayout.current.touch
    FocusCard(
        onClick = { if (!loading) onClick() },
        modifier = modifier
            .heightIn(min = if (large) ZumrosDimens.ButtonLargeMinHeight else ZumrosDimens.ButtonMinHeight)
            .semantics { role = Role.Button },
        enabled = enabled,
        container = if (filledAtRest) ZumrosColors.Accent else ZumrosColors.SurfaceRaised,
        focusedContainer = if (primary) ZumrosColors.Accent else ZumrosColors.SurfaceFocused,
        contentColor = when {
            filledAtRest -> ZumrosColors.OnAccent
            primary -> ZumrosColors.Accent
            else -> ZumrosColors.TextPrimary
        },
        focusedContentColor = if (primary) ZumrosColors.OnAccent else ZumrosColors.TextPrimary,
        disabledContainer = ZumrosColors.Surface,
        border = Border(
            BorderStroke(ZumrosDimens.BorderThin, if (primary) ZumrosColors.Accent else ZumrosColors.Outline),
            shape = ZumrosShapes.Card,
        ),
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = ZumrosDimens.SpaceL, vertical = ZumrosDimens.SpaceSm)
                .testTag(TAG_BUTTON_CONTENT),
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
            Text(text = text, style = if (large) ZumrosType.Title else ZumrosType.Heading, maxLines = 1)
        }
    }
}

const val TAG_BUTTON_LOADING = "button-loading"
const val TAG_BUTTON_CONTENT = "button-content"
