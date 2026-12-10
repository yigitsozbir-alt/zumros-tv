package tv.zumros.app.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import tv.zumros.app.R
import tv.zumros.app.core.playback.PlaybackError
import tv.zumros.app.ui.TunedChannel
import tv.zumros.app.ui.channelDisplayName
import tv.zumros.app.ui.components.LoadingIndicator
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.playbackErrorText
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes

/** Shown only after a short delay, so brief stalls don't flash an indicator. */
@Composable
fun BufferingIndicator(modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(ZumrosMotion.BUFFERING_INDICATOR_DELAY_MS)
        visible = true
    }
    if (!visible) return
    Column(
        modifier = modifier
            .testTag(TAG_BUFFERING)
            .background(ZumrosColors.Scrim, ZumrosShapes.Panel)
            .padding(ZumrosDimens.SpaceL),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
    ) {
        LoadingIndicator()
        Text(
            text = stringResource(R.string.playback_buffering),
            style = MaterialTheme.typography.bodyLarge,
            color = ZumrosColors.TextSecondary,
        )
    }
}

/**
 * Shown at once, unlike [BufferingIndicator]: recovery starts only after the stream failed or
 * stalled. [address] is the channel's address being tried, from 1 (the playlist's own).
 */
@Composable
fun RecoveryIndicator(address: Int, addresses: Int, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .testTag(TAG_RECOVERING)
            .background(ZumrosColors.Scrim, ZumrosShapes.Panel)
            .padding(ZumrosDimens.SpaceL),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
    ) {
        LoadingIndicator()
        Text(
            text = if (address <= 1) {
                stringResource(R.string.playback_reconnecting)
            } else {
                stringResource(R.string.playback_trying_backup, address - 1, addresses - 1)
            },
            style = MaterialTheme.typography.bodyLarge,
            color = ZumrosColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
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
        style = MaterialTheme.typography.bodyLarge,
        color = ZumrosColors.TextSecondary,
        modifier = modifier
            .testTag(TAG_UNSTABLE)
            .background(ZumrosColors.Scrim, ZumrosShapes.Panel)
            .padding(horizontal = ZumrosDimens.SpaceL, vertical = ZumrosDimens.SpaceM),
    )
}

/**
 * [triedAddresses] is how many of the channel's streams recovery tried before giving up.
 * [onChannelList] is null where the channel list already has a button beside the panel.
 */
@Composable
fun PlaybackErrorPanel(
    error: PlaybackError,
    triedAddresses: Int,
    channel: TunedChannel?,
    canSkip: Boolean,
    onRetry: () -> Unit,
    onNextChannel: () -> Unit,
    onChannelList: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val retryFocus = remember { FocusRequester() }
    Column(
        modifier = modifier
            .testTag(TAG_ERROR_PANEL)
            .widthIn(max = ZumrosDimens.ErrorPanelWidth)
            .fillMaxWidth()
            .background(ZumrosColors.Surface, ZumrosShapes.Panel)
            .padding(ZumrosDimens.SpaceXl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
    ) {
        if (channel != null) {
            Text(
                text = "${channel.number}  ${channelDisplayName(channel.name, channel.number)}",
                style = MaterialTheme.typography.titleMedium,
                color = ZumrosColors.TextSecondary,
                maxLines = 1,
            )
        }
        WarningMark()
        Text(
            text = stringResource(R.string.playback_error_title),
            style = MaterialTheme.typography.headlineSmall,
            color = ZumrosColors.TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = playbackErrorText(error),
            style = MaterialTheme.typography.bodyLarge,
            color = ZumrosColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
        if (triedAddresses > 1) {
            Text(
                text = pluralStringResource(R.plurals.playback_tried_streams, triedAddresses, triedAddresses),
                style = MaterialTheme.typography.bodyLarge,
                color = ZumrosColors.TextSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag(TAG_TRIED_STREAMS),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM)) {
            ZumrosButton(
                text = stringResource(R.string.action_retry),
                onClick = onRetry,
                primary = true,
                modifier = Modifier.focusRequester(retryFocus).testTag(TAG_RETRY),
            )
            if (onChannelList != null) {
                ZumrosButton(
                    text = stringResource(R.string.action_channel_list),
                    onClick = onChannelList,
                    modifier = Modifier.testTag(TAG_ERROR_CHANNEL_LIST),
                )
            }
            if (canSkip) {
                ZumrosButton(
                    text = stringResource(R.string.action_next_channel),
                    onClick = onNextChannel,
                    modifier = Modifier.testTag(TAG_NEXT_CHANNEL),
                )
            }
        }
    }
    LaunchedEffect(error, channel?.key) { retryFocus.requestFocus() }
}

/** A warning triangle in the error colour, drawn: the app carries no icon set. */
@Composable
private fun WarningMark() {
    Canvas(Modifier.size(ZumrosDimens.WarningIconSize)) {
        val stroke = size.minDimension * WARNING_STROKE_FRACTION
        val triangle = Path().apply {
            moveTo(size.width / 2, stroke)
            lineTo(size.width - stroke, size.height - stroke)
            lineTo(stroke, size.height - stroke)
            close()
        }
        drawPath(triangle, ZumrosColors.Error, style = Stroke(width = stroke, join = StrokeJoin.Round))
        val x = size.width / 2
        drawLine(ZumrosColors.Error, Offset(x, size.height * 0.38f), Offset(x, size.height * 0.64f), stroke, StrokeCap.Round)
        drawCircle(ZumrosColors.Error, stroke * 0.7f, Offset(x, size.height * 0.78f))
    }
}

private const val WARNING_STROKE_FRACTION = 0.08f

const val TAG_BUFFERING = "buffering"
const val TAG_RECOVERING = "recovering"
const val TAG_UNSTABLE = "unstable-connection"
const val TAG_TRIED_STREAMS = "tried-streams"
const val TAG_ERROR_PANEL = "error-panel"
const val TAG_RETRY = "retry"
const val TAG_ERROR_CHANNEL_LIST = "error-channel-list"
const val TAG_NEXT_CHANNEL = "next-channel"
