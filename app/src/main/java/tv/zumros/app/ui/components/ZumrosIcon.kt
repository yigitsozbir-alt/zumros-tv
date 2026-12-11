package tv.zumros.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens

/** One of the app's own line drawings (`res/drawable/ic_*`), tinted like the text beside it. */
@Composable
fun ZumrosIcon(
    @DrawableRes id: Int,
    modifier: Modifier = Modifier,
    size: Dp = ZumrosDimens.IconSize,
    tint: Color = LocalContentColor.current,
) {
    Icon(painter = painterResource(id), contentDescription = null, modifier = modifier.size(size), tint = tint)
}

/** A square action in a panel's header: an icon alone, named by [label] for the screen reader. */
@Composable
fun IconAction(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusable: Boolean = true,
) {
    FocusCard(
        onClick = onClick,
        focusable = focusable,
        contentColor = ZumrosColors.TextSecondary,
        modifier = modifier
            .size(ZumrosDimens.IconButtonSize)
            .semantics {
                contentDescription = label
                role = Role.Button
            },
    ) {
        ZumrosIcon(icon, Modifier.align(Alignment.Center))
    }
}
