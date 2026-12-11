package tv.zumros.app.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.PairingStatus
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.brand.BrandPage
import tv.zumros.app.ui.components.LoadingIndicator
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.requestSafely
import tv.zumros.app.ui.signInErrorText
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType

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
    val buttonFocus = remember { FocusRequester() }
    val needsButton = status is PairingStatus.Expired || status is PairingStatus.Failed
    // A phone pairs the same way; only the words differ.
    val phone = LocalScreenLayout.current.touch
    BrandPage(
        modifier = modifier.testTag(TAG_PAIRING),
        footer = stringResource(R.string.signin_legal_notice),
    ) {
        Text(
            text = stringResource(if (phone) R.string.pairing_title_phone else R.string.pairing_title),
            style = ZumrosType.Display,
            color = ZumrosColors.TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(ZumrosDimens.SpaceSm))
        if (signedOutByServer) {
            Text(
                text = stringResource(if (phone) R.string.pairing_signed_out_phone else R.string.pairing_signed_out),
                style = ZumrosType.Body,
                color = ZumrosColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(ZumrosDimens.SpaceS))
        }
        Column(
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (status) {
                null, PairingStatus.Starting -> {
                    Spacer(Modifier.height(ZumrosDimens.SpaceL))
                    Progress(stringResource(R.string.pairing_starting))
                }

                is PairingStatus.Waiting -> {
                    Text(
                        text = stringResource(if (phone) R.string.pairing_instructions_phone else R.string.pairing_instructions),
                        style = ZumrosType.Body,
                        color = ZumrosColors.TextSecondary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(ZumrosDimens.SpaceXl))
                    PairingCode(status.code)
                    Spacer(Modifier.height(ZumrosDimens.SpaceXl))
                    Progress(stringResource(R.string.pairing_waiting))
                    Spacer(Modifier.height(ZumrosDimens.SpaceS))
                    Text(
                        text = stringResource(R.string.pairing_validity),
                        style = ZumrosType.Caption,
                        color = ZumrosColors.TextSecondary,
                    )
                }

                PairingStatus.Expired -> Text(
                    text = stringResource(R.string.pairing_expired),
                    style = ZumrosType.Body,
                    color = ZumrosColors.TextSecondary,
                    textAlign = TextAlign.Center,
                )

                is PairingStatus.Failed -> Text(
                    text = signInErrorText(status.error, status.retryAfterSeconds),
                    style = ZumrosType.Body,
                    color = ZumrosColors.Error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag(TAG_PAIRING_ERROR),
                )
            }
        }
        if (needsButton) {
            Spacer(Modifier.height(ZumrosDimens.SpaceXl))
            ZumrosButton(
                text = stringResource(R.string.pairing_new_code),
                onClick = actions::onNewPairingCode,
                primary = true,
                modifier = Modifier
                    .widthIn(min = ZumrosDimens.ButtonMinWidth)
                    .focusRequester(buttonFocus)
                    .testTag(TAG_PAIRING_NEW_CODE),
            )
        }
    }
    LaunchedEffect(needsButton) { if (needsButton) requestSafely(buttonFocus) }
}

/**
 * The code in its frame, in two groups as it is read out and typed. A screen reader hears it
 * letter by letter.
 */
@Composable
private fun PairingCode(code: String) {
    val spoken = stringResource(R.string.pairing_code_description, code.toCharArray().joinToString(" "))
    Box(
        modifier = Modifier
            .widthIn(max = ZumrosDimens.PairingCodeWidth)
            .fillMaxWidth()
            .heightIn(min = ZumrosDimens.PairingCodeHeight)
            .background(ZumrosColors.Card, ZumrosShapes.Card)
            .border(ZumrosDimens.BorderThin, ZumrosColors.Accent, ZumrosShapes.Card)
            .padding(horizontal = ZumrosDimens.SpaceM, vertical = ZumrosDimens.SpaceS),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = code.replace("-", " - "),
            style = ZumrosType.Code,
            color = ZumrosColors.AccentSoft,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier
                .testTag(TAG_PAIRING_CODE)
                .semantics { contentDescription = spoken },
        )
    }
}

@Composable
private fun Progress(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
        LoadingIndicator(size = ZumrosDimens.ProgressSizeSmall, strokeWidth = ZumrosDimens.ProgressStrokeSmall)
        Text(text = label, style = ZumrosType.Body, color = ZumrosColors.TextSecondary)
    }
}

const val TAG_PAIRING = "pairing"
const val TAG_PAIRING_CODE = "pairing-code"
const val TAG_PAIRING_ERROR = "pairing-error"
const val TAG_PAIRING_NEW_CODE = "pairing-new-code"
