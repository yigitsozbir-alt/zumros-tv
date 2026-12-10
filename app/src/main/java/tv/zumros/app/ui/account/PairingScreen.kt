package tv.zumros.app.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.em
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.PairingStatus
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.brand.BrandMark
import tv.zumros.app.ui.brand.BrandMarkSize
import tv.zumros.app.ui.brand.brandBackground
import tv.zumros.app.ui.components.LoadingIndicator
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.blockTouchesBelow
import tv.zumros.app.ui.signInErrorText
import tv.zumros.app.ui.theme.ZumrosBrandType
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes

/**
 * The sign-in screen of a pairing build: the TV shows a code and the administrator approves it
 * in the panel. Nothing is typed on the TV; a button appears only when a new code is needed.
 */
@Composable
fun PairingScreen(
    status: PairingStatus?,
    signedOutByServer: Boolean,
    actions: TvActions,
    modifier: Modifier = Modifier,
) {
    val layout = LocalScreenLayout.current
    val buttonFocus = remember { FocusRequester() }
    Box(
        modifier = modifier
            .testTag(TAG_PAIRING)
            .fillMaxSize()
            .blockTouchesBelow()
            .brandBackground()
            .padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = ZumrosDimens.FormContentWidth)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
        ) {
            BrandMark(size = BrandMarkSize.Small)
            Text(
                text = stringResource(R.string.pairing_title),
                style = MaterialTheme.typography.headlineMedium,
                color = ZumrosColors.TextPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            if (signedOutByServer) {
                Text(
                    text = stringResource(R.string.pairing_signed_out),
                    style = MaterialTheme.typography.bodyLarge,
                    color = ZumrosColors.TextSecondary,
                    textAlign = TextAlign.Center,
                )
            }
            Column(
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
            ) {
                when (status) {
                    null, PairingStatus.Starting -> Progress(stringResource(R.string.pairing_starting))
                    is PairingStatus.Waiting -> {
                        Text(
                            text = stringResource(R.string.pairing_instructions),
                            style = MaterialTheme.typography.bodyLarge,
                            color = ZumrosColors.TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                        PairingCode(status.code)
                        Progress(stringResource(R.string.pairing_waiting))
                        Text(
                            text = stringResource(R.string.pairing_validity),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZumrosColors.TextSecondary,
                        )
                    }
                    PairingStatus.Expired -> Text(
                        text = stringResource(R.string.pairing_expired),
                        style = MaterialTheme.typography.bodyLarge,
                        color = ZumrosColors.TextSecondary,
                        textAlign = TextAlign.Center,
                    )
                    is PairingStatus.Failed -> Text(
                        text = signInErrorText(status.error, status.retryAfterSeconds),
                        style = MaterialTheme.typography.bodyLarge,
                        color = ZumrosColors.Error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag(TAG_PAIRING_ERROR),
                    )
                }
            }
            if (status is PairingStatus.Expired || status is PairingStatus.Failed) {
                ZumrosButton(
                    text = stringResource(R.string.pairing_new_code),
                    onClick = actions::onNewPairingCode,
                    primary = true,
                    modifier = Modifier.focusRequester(buttonFocus).testTag(TAG_PAIRING_NEW_CODE),
                )
            }
            Text(
                text = stringResource(R.string.signin_legal_notice),
                style = MaterialTheme.typography.bodySmall,
                color = ZumrosColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
    val needsButton = status is PairingStatus.Expired || status is PairingStatus.Failed
    LaunchedEffect(needsButton) { if (needsButton) buttonFocus.requestFocus() }
}

@Composable
private fun PairingCode(code: String) {
    val spoken = stringResource(R.string.pairing_code_description, code.toCharArray().joinToString(" "))
    Box(
        modifier = Modifier
            .background(ZumrosColors.Surface, ZumrosShapes.Panel)
            .border(ZumrosDimens.BorderThin, ZumrosColors.Accent, ZumrosShapes.Panel)
            .padding(
                horizontal = ZumrosDimens.PairingCodePaddingHorizontal,
                vertical = ZumrosDimens.PairingCodePaddingVertical,
            ),
    ) {
        Text(
            text = code,
            style = MaterialTheme.typography.displayMedium.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = ZumrosBrandType.PAIRING_CODE_LETTER_SPACING_EM.em,
            ),
            color = ZumrosColors.Accent,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .testTag(TAG_PAIRING_CODE)
                .semantics { contentDescription = spoken },
        )
    }
}

@Composable
private fun Progress(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
        LoadingIndicator()
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = ZumrosColors.TextSecondary)
    }
}

const val TAG_PAIRING = "pairing"
const val TAG_PAIRING_CODE = "pairing-code"
const val TAG_PAIRING_ERROR = "pairing-error"
const val TAG_PAIRING_NEW_CODE = "pairing-new-code"
