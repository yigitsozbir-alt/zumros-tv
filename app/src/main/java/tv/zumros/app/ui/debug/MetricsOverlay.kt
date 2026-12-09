package tv.zumros.app.ui.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.core.playback.PlaybackMetrics
import tv.zumros.app.core.playback.PlaybackTuning
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes

private const val BITS_PER_KILOBIT = 1_000
private const val BYTES_PER_MB = 1024 * 1024

/** Debug builds only. Values are local measurements; nothing is stored or sent. */
@Composable
fun MetricsOverlay(metrics: PlaybackMetrics, tuning: PlaybackTuning, modifier: Modifier = Modifier) {
    val snapshot by metrics.snapshot.collectAsStateWithLifecycle()
    val none = stringResource(R.string.metrics_none)
    Column(
        modifier = modifier
            .testTag(TAG_METRICS)
            .width(ZumrosDimens.MetricsPanelWidth)
            .background(ZumrosColors.Scrim, ZumrosShapes.Panel)
            .padding(ZumrosDimens.SpaceS),
    ) {
        Line(stringResource(R.string.metrics_startup, msText(snapshot.startupToFirstFrameMs, none)))
        Line(
            stringResource(
                R.string.metrics_switch,
                msText(snapshot.lastSwitchMs, none),
                msText(snapshot.medianSwitchMs, none),
                snapshot.switchSampleCount,
            ),
        )
        Line(stringResource(R.string.metrics_rebuffers, snapshot.rebufferCount, snapshot.rebufferTotalMs))
        Line(stringResource(R.string.metrics_dropped, snapshot.droppedFrames))
        Line(stringResource(R.string.metrics_errors, snapshot.errorCount, snapshot.lastError ?: none))
        Line(stringResource(R.string.metrics_decoder, snapshot.decoderName ?: none))
        Line(
            stringResource(
                R.string.metrics_video,
                snapshot.videoWidth,
                snapshot.videoHeight,
                snapshot.videoBitrate.coerceAtLeast(0) / BITS_PER_KILOBIT,
            ),
        )
        Line(stringResource(R.string.metrics_bandwidth, snapshot.bandwidthEstimateBps / BITS_PER_KILOBIT))
        Line(
            stringResource(
                R.string.metrics_tuning,
                tuning.memoryClassMb,
                tuning.lowRamDevice,
                tuning.targetBufferBytes / BYTES_PER_MB,
            ),
        )
        Line(
            stringResource(
                R.string.metrics_buffer_profile,
                tuning.profile.name,
                tuning.bufferForPlaybackMs,
                tuning.bufferForPlaybackAfterRebufferMs,
            ),
        )
    }
}

@Composable
private fun msText(value: Long?, none: String): String =
    if (value == null) none else stringResource(R.string.metrics_ms, value)

@Composable
private fun Line(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = ZumrosColors.TextSecondary, maxLines = 1)
}

const val TAG_METRICS = "metrics"
