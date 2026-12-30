package tv.zumros.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.TunedChannel
import tv.zumros.app.ui.channelDisplayName
import tv.zumros.app.ui.components.ChannelMonogram
import tv.zumros.app.ui.components.LoadingIndicator
import tv.zumros.app.ui.components.ZumrosIcon
import tv.zumros.app.ui.components.enterFrom
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType

/**
 * The channel's bar across the bottom of the picture: its number, its tile and its name, then
 * what is known about it. It comes with a channel change or a press, stays for the time chosen
 * in the settings and goes; it never takes focus.
 *
 * The second column shows only what the app really knows: the channel's category and, while
 * it matters, the state of its stream. A programme's name belongs here once a guide supplies one.
 *
 * [backup] is the backup address playing and how many the channel has, or null on its own address.
 */
@Composable
fun InfoBanner(
    channel: TunedChannel,
    loading: Boolean,
    testMode: Boolean,
    modifier: Modifier = Modifier,
    backup: Pair<Int, Int>? = null,
    /** The room this device is in: its name and people, and how this device stands to it. */
    room: Pair<String, String>? = null,
) {
    val layout = LocalScreenLayout.current
    val name = channelDisplayName(channel.name, channel.number)
    val frame = if (layout.compact) {
        // Under the video of an upright phone it is part of the page, not a layer over the picture.
        Modifier
            .fillMaxWidth()
            .heightIn(min = ZumrosDimens.BannerHeight)
            .background(ZumrosColors.Surface, ZumrosShapes.Panel)
    } else {
        Modifier
            .fillMaxWidth()
            .height(ZumrosDimens.BannerHeight)
            .enterFrom(offsetY = ZumrosMotion.BannerEnterOffset, durationMs = ZumrosMotion.BANNER_ENTER_MS)
            .background(ZumrosColors.Panel, ZumrosShapes.Panel)
    }
    Row(
        modifier = modifier
            .testTag(TAG_BANNER)
            .then(frame)
            .padding(horizontal = ZumrosDimens.SpaceL, vertical = ZumrosDimens.SpaceSm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceL),
    ) {
        Text(text = channel.number.toString(), style = ZumrosType.Numeral, color = ZumrosColors.Accent, maxLines = 1)
        ChannelMonogram(name = name, size = ZumrosDimens.BannerTileSize, style = ZumrosType.Title)
        if (layout.compact) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXs)) {
                Text(
                    text = name,
                    style = ZumrosType.Title,
                    color = ZumrosColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Details(channel.group, loading, backup, hint = null, hintLines = 1)
            }
        } else {
            Text(
                text = name,
                style = ZumrosType.Title,
                color = ZumrosColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // Short names leave the second column where the eye expects it; a long one may push it.
                modifier = Modifier.weight(1f, fill = false).widthIn(min = ZumrosDimens.BannerNameMinWidth),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXs)) {
                Details(
                    group = channel.group,
                    loading = loading,
                    backup = backup,
                    // The room takes the hint's place: both do not fit, and in a room Right is the key to know.
                    hint = when {
                        room != null -> null
                        layout.touch -> stringResource(R.string.banner_hint_touch_short)
                        else -> stringResource(R.string.banner_hint)
                    },
                    // A narrow phone has no room for the hint on one line.
                    hintLines = if (layout.touch) 2 else 1,
                )
            }
        }
        if (room != null) RoomPart(room)
        if (testMode) {
            Text(
                text = stringResource(R.string.test_mode_label),
                style = ZumrosType.Label,
                color = ZumrosColors.Accent,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun RowScope.RoomPart(room: Pair<String, String>) {
    Row(
        modifier = Modifier.weight(1f).testTag(TAG_BANNER_ROOM),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
    ) {
        ZumrosIcon(R.drawable.ic_seats, size = ZumrosDimens.SpaceL, tint = ZumrosColors.Accent)
        Column(verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXs)) {
            Text(room.first, style = ZumrosType.Body, color = ZumrosColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(room.second, style = ZumrosType.Caption, color = ZumrosColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The category, then one line about the stream: opening, on a backup, or how to move on. */
@Composable
private fun Details(group: String?, loading: Boolean, backup: Pair<Int, Int>?, hint: String?, hintLines: Int) {
    if (group != null) {
        Text(
            text = group,
            style = ZumrosType.Body,
            color = ZumrosColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(TAG_BANNER_GROUP),
        )
    }
    when {
        loading -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
            modifier = Modifier.testTag(TAG_BANNER_LOADING),
        ) {
            LoadingIndicator(size = ZumrosDimens.ProgressSizeTiny, strokeWidth = ZumrosDimens.ProgressStrokeSmall)
            Text(
                text = stringResource(R.string.playback_loading),
                style = ZumrosType.Caption,
                color = ZumrosColors.TextSecondary,
                maxLines = 1,
            )
        }

        backup != null -> Text(
            text = stringResource(R.string.banner_backup, backup.first, backup.second),
            style = ZumrosType.Caption,
            color = ZumrosColors.TextSecondary,
            maxLines = 1,
            modifier = Modifier.testTag(TAG_BANNER_BACKUP),
        )

        hint != null -> Text(
            text = hint,
            style = ZumrosType.Caption,
            color = ZumrosColors.TextSecondary,
            maxLines = hintLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

const val TAG_BANNER = "banner"
const val TAG_BANNER_GROUP = "banner-group"
const val TAG_BANNER_LOADING = "banner-loading"
const val TAG_BANNER_BACKUP = "banner-backup"
const val TAG_BANNER_ROOM = "banner-room"
