package tv.zumros.app.ui.account

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.brand.BrandMark
import tv.zumros.app.ui.brand.BrandMarkSize
import tv.zumros.app.ui.brand.brandBackground
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.blockTouchesBelow
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens

/**
 * The device has no network, and what would be on screen cannot work without one. It says so
 * plainly instead of failing later; it goes away by itself once a network appears, and Try
 * again looks at once.
 */
@Composable
fun ConnectionScreen(onCheckConnection: () -> Unit, modifier: Modifier = Modifier) {
    val retryFocus = remember { FocusRequester() }
    val layout = LocalScreenLayout.current
    Box(
        modifier = modifier
            .testTag(TAG_CONNECTION)
            .fillMaxSize()
            .blockTouchesBelow()
            .brandBackground()
            .padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = ZumrosDimens.FormContentWidth)
                .semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
        ) {
            BrandMark(size = BrandMarkSize.Small)
            NoNetworkMark()
            Text(
                text = stringResource(R.string.connection_title),
                style = MaterialTheme.typography.headlineMedium,
                color = ZumrosColors.TextPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.connection_body),
                style = MaterialTheme.typography.bodyLarge,
                color = ZumrosColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
            ZumrosButton(
                text = stringResource(R.string.action_retry),
                onClick = onCheckConnection,
                primary = true,
                modifier = Modifier.focusRequester(retryFocus).testTag(TAG_CONNECTION_RETRY),
            )
        }
    }
    LaunchedEffect(Unit) { retryFocus.requestFocus() }
}

/**
 * Wi-Fi arcs with a crossed circle at their lower right, drawn: the app carries no icon set.
 * Decorative, so it has no semantics; the title says the same.
 */
@Composable
private fun NoNetworkMark() {
    Canvas(
        Modifier
            .size(ZumrosDimens.ConnectionIconSize)
            // Its own layer, so the gap around the crossed circle is cut from the arcs only.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        val unit = size.minDimension
        val stroke = Stroke(width = unit * MARK_STROKE_FRACTION, cap = StrokeCap.Round)
        val origin = Offset(size.width / 2, size.height * MARK_ORIGIN_Y_FRACTION)
        MARK_ARC_RADIUS_FRACTIONS.forEach { fraction ->
            val radius = unit * fraction
            drawArc(
                color = ZumrosColors.Accent,
                startAngle = MARK_ARC_START_DEGREES,
                sweepAngle = MARK_ARC_SWEEP_DEGREES,
                useCenter = false,
                topLeft = Offset(origin.x - radius, origin.y - radius),
                size = Size(radius * 2, radius * 2),
                style = stroke,
            )
        }
        drawCircle(ZumrosColors.Accent, unit * MARK_DOT_RADIUS_FRACTION, origin)

        val badge = Offset(size.width * MARK_BADGE_X_FRACTION, size.height * MARK_BADGE_Y_FRACTION)
        val badgeRadius = unit * MARK_BADGE_RADIUS_FRACTION
        drawCircle(ZumrosColors.Background, badgeRadius + unit * MARK_BADGE_GAP_FRACTION, badge, blendMode = BlendMode.Clear)
        drawCircle(ZumrosColors.Accent, badgeRadius, badge, style = stroke)
        val arm = unit * MARK_CROSS_ARM_FRACTION
        drawLine(ZumrosColors.Accent, badge - Offset(arm, arm), badge + Offset(arm, arm), stroke.width, StrokeCap.Round)
        drawLine(ZumrosColors.Accent, badge + Offset(-arm, arm), badge + Offset(arm, -arm), stroke.width, StrokeCap.Round)
    }
}

/** The mark's geometry, as fractions of its size. The arcs open upward from the dot. */
private const val MARK_STROKE_FRACTION = 0.06f
private const val MARK_ORIGIN_Y_FRACTION = 0.78f
private val MARK_ARC_RADIUS_FRACTIONS = listOf(0.22f, 0.40f, 0.58f)
private const val MARK_ARC_START_DEGREES = 225f
private const val MARK_ARC_SWEEP_DEGREES = 90f
private const val MARK_DOT_RADIUS_FRACTION = 0.06f
private const val MARK_BADGE_X_FRACTION = 0.82f
private const val MARK_BADGE_Y_FRACTION = 0.76f
private const val MARK_BADGE_RADIUS_FRACTION = 0.15f
private const val MARK_BADGE_GAP_FRACTION = 0.08f
private const val MARK_CROSS_ARM_FRACTION = 0.06f

const val TAG_CONNECTION = "connection"
const val TAG_CONNECTION_RETRY = "connection-retry"
