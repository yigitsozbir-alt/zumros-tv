package tv.zumros.app.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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

const val TAG_CONNECTION = "connection"
const val TAG_CONNECTION_RETRY = "connection-retry"
