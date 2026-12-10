package tv.zumros.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.TunedChannel
import tv.zumros.app.ui.channelDisplayName
import tv.zumros.app.ui.components.ChannelMonogram
import tv.zumros.app.ui.components.LoadingIndicator
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes

@Composable
fun InfoBanner(
    channel: TunedChannel,
    loading: Boolean,
    testMode: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .testTag(TAG_BANNER)
            .fillMaxWidth()
            .background(ZumrosColors.Scrim, ZumrosShapes.Panel)
            .padding(horizontal = ZumrosDimens.SpaceL, vertical = ZumrosDimens.SpaceM),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceL),
    ) {
        Text(
            text = channel.number.toString(),
            style = MaterialTheme.typography.displaySmall,
            color = ZumrosColors.Accent,
        )
        ChannelMonogram(
            name = channelDisplayName(channel.name, channel.number),
            size = ZumrosDimens.BannerTileSize,
            style = MaterialTheme.typography.headlineSmall,
        )
        Box(
            Modifier
                .width(ZumrosDimens.BorderThin)
                .height(ZumrosDimens.BannerDividerHeight)
                .background(ZumrosColors.SurfaceRaised),
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = channelDisplayName(channel.name, channel.number),
                style = MaterialTheme.typography.headlineSmall,
                color = ZumrosColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = channel.group ?: stringResource(if (LocalScreenLayout.current.touch) R.string.banner_hint_touch else R.string.banner_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = ZumrosColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LoadingIndicator(size = ZumrosDimens.ProgressSizeSmall, strokeWidth = ZumrosDimens.ProgressStrokeSmall)
                Spacer(Modifier.width(ZumrosDimens.SpaceS))
                Text(
                    text = stringResource(R.string.playback_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZumrosColors.TextSecondary,
                )
            }
        }
        if (testMode) {
            Text(
                text = stringResource(R.string.test_mode_label),
                style = MaterialTheme.typography.labelLarge,
                color = ZumrosColors.Accent,
            )
        }
    }
}

const val TAG_BANNER = "banner"
