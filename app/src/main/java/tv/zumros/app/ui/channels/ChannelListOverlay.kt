package tv.zumros.app.ui.channels

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.ui.PlaylistNotice
import tv.zumros.app.ui.channelDisplayName
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.playlistNoticeText
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes

private const val CHANNEL_ROW = "channel-row"
private const val ROWS_ABOVE_FOCUS = 3

/**
 * Channel list over the playing video. It opens focused on the playing channel; focus is
 * restored by channel key, never by position. Nothing outside it is focusable while it is open.
 */
@Composable
fun ChannelListOverlay(
    channels: List<Channel>,
    playingKey: String?,
    notice: PlaylistNotice?,
    onChannelSelected: (String) -> Unit,
    onChangePlaylist: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playingIndex = remember(channels, playingKey) {
        channels.indexOfFirst { it.key == playingKey }.coerceAtLeast(0)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (playingIndex - ROWS_ABOVE_FOCUS).coerceAtLeast(0))
    val initialFocus = remember { FocusRequester() }
    var pendingFocusKey by remember { mutableStateOf(channels.getOrNull(playingIndex)?.key) }

    Column(
        modifier = modifier
            .testTag(TAG_CHANNEL_LIST)
            .fillMaxHeight()
            .width(ZumrosDimens.ChannelListWidth)
            .background(ZumrosColors.Surface)
            .padding(start = ZumrosDimens.SafeHorizontal, end = ZumrosDimens.SpaceL, top = ZumrosDimens.SafeVertical),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.channel_list_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = ZumrosColors.TextPrimary,
                )
                Text(
                    text = pluralStringResource(R.plurals.channel_list_count, channels.size, channels.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZumrosColors.TextSecondary,
                )
            }
            ZumrosButton(
                text = stringResource(R.string.channel_list_change_playlist),
                onClick = onChangePlaylist,
                modifier = Modifier.testTag(TAG_CHANGE_PLAYLIST),
            )
        }
        if (notice != null) {
            Text(
                text = playlistNoticeText(notice, channels.size),
                style = MaterialTheme.typography.bodySmall,
                color = ZumrosColors.TextSecondary,
                modifier = Modifier.padding(top = ZumrosDimens.SpaceS),
            )
        }
        Spacer(Modifier.height(ZumrosDimens.SpaceM))
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXs),
            contentPadding = PaddingValues(top = ZumrosDimens.SpaceXs, bottom = ZumrosDimens.SafeVertical),
        ) {
            items(channels, key = { it.key }, contentType = { CHANNEL_ROW }) { channel ->
                val focusTarget = channel.key == pendingFocusKey
                ChannelRow(
                    channel = channel,
                    playing = channel.key == playingKey,
                    onClick = { onChannelSelected(channel.key) },
                    modifier = if (focusTarget) Modifier.focusRequester(initialFocus) else Modifier,
                )
                if (focusTarget) {
                    LaunchedEffect(Unit) {
                        initialFocus.requestFocus()
                        pendingFocusKey = null
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelRow(
    channel: Channel,
    playing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playingDescription = stringResource(R.string.channel_playing)
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .testTag(channelTag(channel.key))
            .semantics { if (playing) stateDescription = playingDescription },
        shape = ClickableSurfaceDefaults.shape(shape = ZumrosShapes.Panel),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = ZumrosColors.Transparent,
            contentColor = ZumrosColors.TextPrimary,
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
        Row(
            modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceS, vertical = ZumrosDimens.SpaceS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(ZumrosDimens.PlayingMarkerWidth)
                    .height(ZumrosDimens.PlayingMarkerHeight)
                    .background(if (playing) ZumrosColors.Accent else ZumrosColors.Transparent, ZumrosShapes.Panel),
            )
            Text(
                text = channel.number.toString(),
                style = MaterialTheme.typography.bodyLarge,
                color = if (playing) ZumrosColors.Accent else ZumrosColors.TextSecondary,
                modifier = Modifier
                    .padding(start = ZumrosDimens.SpaceS)
                    .width(ZumrosDimens.ChannelNumberWidth),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = channelDisplayName(channel.name, channel.number),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (channel.group != null) {
                    Text(
                        text = channel.group,
                        style = MaterialTheme.typography.bodySmall,
                        color = ZumrosColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

const val TAG_CHANNEL_LIST = "channel-list"
const val TAG_CHANGE_PLAYLIST = "change-playlist"

fun channelTag(key: String) = "channel:$key"
