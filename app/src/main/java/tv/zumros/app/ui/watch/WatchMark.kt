package tv.zumros.app.ui.watch

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosType

/** Watch Party's own mark, the two seats and its name; it stands in the logo's place in a room. */
@Composable
fun WatchMark(modifier: Modifier = Modifier) {
    val name = stringResource(R.string.watch_name)
    Row(
        modifier = modifier.testTag(TAG_WATCH_MARK).clearAndSetSemantics { contentDescription = name },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
    ) {
        Image(
            painter = painterResource(R.drawable.watch_mark),
            contentDescription = null,
            modifier = Modifier.height(ZumrosDimens.WatchMarkMedium).aspectRatio(MARK_ASPECT),
        )
        Text(text = name, style = ZumrosType.WordmarkSmall, color = ZumrosColors.TextPrimary, maxLines = 1)
    }
}

private const val MARK_ASPECT = 56f / 30f

const val TAG_WATCH_MARK = "watch-mark"
