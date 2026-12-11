package tv.zumros.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import tv.zumros.app.R
import tv.zumros.app.core.playback.PlaybackError
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.TunedChannel
import tv.zumros.app.ui.channelDisplayName
import tv.zumros.app.ui.components.LoadingIndicator
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.blockTouchesBelow
import tv.zumros.app.ui.components.enterFrom
import tv.zumros.app.ui.playbackErrorText
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType

/** Shown only after a short delay, so brief stalls don't flash an indicator. */
@Composable
fun BufferingIndicator(modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(ZumrosMotion.BUFFERING_INDICATOR_DELAY_MS)
        visible = true
    }
    if (!visible) return
    StatusCard(text = stringResource(R.string.playback_buffering), modifier = modifier.testTag(TAG_BUFFERING))
}

/**
 * Shown at once, unlike [BufferingIndicator]: recovery starts only after the stream failed or
 * stalled. [address] is the channel's address being tried, from 1 (the playlist's own).
 */
@Composable
fun RecoveryIndicator(address: Int, addresses: Int, modifier: Modifier = Modifier) {
    StatusCard(
        text = if (address <= 1) {
            stringResource(R.string.playback_reconnecting)
        } else {
            stringResource(R.string.playback_trying_backup, address - 1, addresses - 1)
        },
        modifier = modifier.testTag(TAG_RECOVERING),
    )
}

/** Progress and one line about it, on a small card in the middle of the picture. */
@Composable
private fun StatusCard(text: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(ZumrosColors.Panel, ZumrosShapes.Panel)
            .padding(horizontal = ZumrosDimens.SpaceXl, vertical = ZumrosDimens.SpaceL),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
    ) {
        LoadingIndicator()
        Text(text = text, style = ZumrosType.Body, color = ZumrosColors.TextSecondary, textAlign = TextAlign.Center)
    }
}

/**
 * Playback keeps stalling and the channel has no other stream to switch to. It goes on
 * playing; this only says why it stalls. It takes no focus, so remote keys stay on the video.
 */
@Composable
fun UnstableConnectionNotice(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.playback_unstable_connection),
        style = ZumrosType.Body,
        color = ZumrosColors.TextSecondary,
        modifier = modifier
            .testTag(TAG_UNSTABLE)
            .background(ZumrosColors.Panel, ZumrosShapes.Panel)
            .padding(horizontal = ZumrosDimens.SpaceL, vertical = ZumrosDimens.SpaceSm),
    )
}

/**
 * A channel that could not be opened: what happened, said calmly, and the two ways on. Try
 * again has focus; Up and Down still change channel behind the panel. It never offers another
 * channel by itself.
 *
 * [triedAddresses] is how many of the channel's streams recovery tried before giving up.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaybackErrorPanel(
    error: PlaybackError,
    triedAddresses: Int,
    channel: TunedChannel?,
    onRetry: () -> Unit,
    onChannelList: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retryFocus = remember { FocusRequester() }
    val compact = LocalScreenLayout.current.compact
    Column(
        modifier = modifier
            .testTag(TAG_ERROR_PANEL)
            .widthIn(max = ZumrosDimens.ErrorPanelWidth)
            .fillMaxWidth()
            .then(if (compact) Modifier else Modifier.enterFrom(offsetY = ZumrosMotion.PanelEnterOffset))
            .blockTouchesBelow()
            .background(if (compact) ZumrosColors.Surface else ZumrosColors.Dialog, ZumrosShapes.Panel)
            .padding(
                horizontal = ZumrosDimens.SpaceXl,
                vertical = if (compact) ZumrosDimens.SpaceL else ZumrosDimens.ErrorPanelPaddingVertical,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (channel != null) {
            Text(
                text = stringResource(
                    R.string.channel_number_and_name,
                    channel.number,
                    channelDisplayName(channel.name, channel.number),
                ),
                style = ZumrosType.Label,
                color = ZumrosColors.Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(TAG_ERROR_CHANNEL),
            )
            Spacer(Modifier.height(ZumrosDimens.SpaceS))
        }
        Text(
            text = stringResource(R.string.playback_error_title),
            style = ZumrosType.Display,
            color = ZumrosColors.TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(ZumrosDimens.SpaceSm))
        Text(
            text = playbackErrorText(error),
            style = ZumrosType.Body,
            color = ZumrosColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
        if (triedAddresses > 1) {
            Text(
                text = pluralStringResource(R.plurals.playback_tried_streams, triedAddresses, triedAddresses),
                style = ZumrosType.Body,
                color = ZumrosColors.TextSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag(TAG_TRIED_STREAMS),
            )
        }
        Spacer(Modifier.height(ZumrosDimens.SpaceXl))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceL, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
        ) {
            ZumrosButton(
                text = stringResource(R.string.action_retry),
                onClick = onRetry,
                primary = true,
                modifier = Modifier
                    .widthIn(min = ZumrosDimens.ButtonMinWidth)
                    .focusRequester(retryFocus)
                    .testTag(TAG_RETRY),
            )
            ZumrosButton(
                text = stringResource(R.string.action_channel_list),
                onClick = onChannelList,
                modifier = Modifier.widthIn(min = ZumrosDimens.ButtonMinWidth).testTag(TAG_ERROR_CHANNEL_LIST),
            )
        }
    }
    LaunchedEffect(error, channel?.key) { retryFocus.requestFocus() }
}

const val TAG_BUFFERING = "buffering"
const val TAG_RECOVERING = "recovering"
const val TAG_UNSTABLE = "unstable-connection"
const val TAG_TRIED_STREAMS = "tried-streams"
const val TAG_ERROR_PANEL = "error-panel"
const val TAG_ERROR_CHANNEL = "error-channel"
const val TAG_RETRY = "retry"
const val TAG_ERROR_CHANNEL_LIST = "error-channel-list"
