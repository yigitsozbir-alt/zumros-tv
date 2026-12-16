package tv.zumros.app.ui.update

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import tv.zumros.app.R
import tv.zumros.app.core.update.UpdateFlow
import tv.zumros.app.core.update.UpdateProblem
import tv.zumros.app.core.update.UpdateState
import tv.zumros.app.ui.brand.BrandPage
import tv.zumros.app.ui.components.ProgressBar
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.requestSafely
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType

/** What the update screen asks for; the update's ViewModel answers. */
@Stable
interface UpdateActions {
    /** GÜNCELLE, and TEKRAR DENE after a failure. */
    fun onUpdate()

    /** Offered only where the device cannot install the update, or once the same update failed again. */
    fun onContinue()
}

/**
 * [content], the app, with the mandatory update over it while [update] blocks it. Behind the
 * update the app takes no key, keeps no focus and is not read out, and Back calls [onLeave]
 * instead of reaching it; when the update lets it go, focus returns to where it was in it.
 */
@Composable
internal fun UpdateGate(
    update: UpdateState,
    installedVersion: String,
    actions: UpdateActions,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val blocking = update as? UpdateState.Blocking
    val blocked = blocking != null
    val blockedNow by rememberUpdatedState(blocked)
    val appFocus = remember { FocusRequester() }
    val updateFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val wasBlocked = remember { BooleanArray(1) }
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { blockedNow }
                // The app may still ask for focus behind the update, as the player does when a channel starts.
                .onFocusChanged { if (blockedNow && it.hasFocus) scope.launch { requestSafely(updateFocus) } }
                .focusRequester(appFocus)
                .focusRestorer()
                .focusGroup()
                // Last in the chain, so that adding it leaves the focus nodes before it, and what they remember, alone.
                .then(if (blocked) Modifier.clearAndSetSemantics {} else Modifier),
        ) {
            content()
        }
        if (blocking != null) {
            UpdateScreen(state = blocking, installedVersion = installedVersion, actions = actions, buttonFocus = updateFocus)
            // Taken as the update appears, so it comes before any Back the app below took earlier.
            BackHandler(onBack = onLeave)
        }
    }
    LaunchedEffect(blocked) {
        // Only a lifted update gives focus back: on a first start the app places its own focus.
        if (blocked) {
            wasBlocked[0] = true
        } else if (wasBlocked[0]) {
            wasBlocked[0] = false
            requestSafely(appFocus)
        }
    }
}

/**
 * The mandatory update, in the brand's own space: what is happening, how far a download has
 * come, and the one way on. The same large button keeps its place and focus through every
 * step: GÜNCELLE, then the step it waits for, then TEKRAR DENE after a failure, which stays on
 * the screen until the viewer tries again and then asks the release again first. Only a device
 * that cannot install from the app, or the same update failing again, also offers to go on
 * without it, and says for how long.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UpdateScreen(
    state: UpdateState.Blocking,
    installedVersion: String,
    actions: UpdateActions,
    modifier: Modifier = Modifier,
    buttonFocus: FocusRequester = remember { FocusRequester() },
) {
    val failure = state as? UpdateState.Failed
    val canContinue = failure?.canContinue == true
    BrandPage(modifier = modifier.testTag(TAG_UPDATE), footer = stringResource(R.string.update_footer)) {
        Column(
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title(state),
                style = ZumrosType.Display,
                color = ZumrosColors.TextPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag(TAG_UPDATE_TITLE).semantics { heading() },
            )
            Spacer(Modifier.height(ZumrosDimens.SpaceSm))
            if (failure == null) {
                Text(
                    text = body(state),
                    style = ZumrosType.Body,
                    color = ZumrosColors.TextSecondary,
                    textAlign = TextAlign.Center,
                )
            } else {
                ErrorPanel(text = body(state))
                if (failure.canPostpone) {
                    Spacer(Modifier.height(ZumrosDimens.SpaceS))
                    Text(
                        text = stringResource(R.string.update_postpone_note, POSTPONE_HOURS),
                        style = ZumrosType.Body,
                        color = ZumrosColors.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag(TAG_UPDATE_POSTPONE),
                    )
                }
            }
        }
        if (state is UpdateState.Downloading) {
            Spacer(Modifier.height(ZumrosDimens.SpaceL))
            DownloadProgress(state)
        }
        Spacer(Modifier.height(ZumrosDimens.SpaceXl))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceL, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ZumrosButton(
                text = buttonText(state),
                onClick = actions::onUpdate,
                primary = true,
                large = true,
                loading = failure == null && state !is UpdateState.Offered,
                modifier = Modifier
                    .widthIn(min = ZumrosDimens.ButtonLargeMinWidth)
                    .focusProperties {
                        // The update is all there is: focus does not leave its buttons.
                        up = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                        left = FocusRequester.Cancel
                        if (!canContinue) right = FocusRequester.Cancel
                    }
                    .focusRequester(buttonFocus)
                    .testTag(TAG_UPDATE_BUTTON),
            )
            if (canContinue) {
                ZumrosButton(
                    text = stringResource(R.string.update_action_continue),
                    onClick = actions::onContinue,
                    modifier = Modifier
                        .widthIn(min = ZumrosDimens.ButtonMinWidth)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                        }
                        .testTag(TAG_UPDATE_CONTINUE),
                )
            }
        }
        Spacer(Modifier.height(ZumrosDimens.SpaceM))
        Text(
            text = stringResource(R.string.update_versions, installedVersion, state.offer.versionName),
            style = ZumrosType.Caption,
            color = ZumrosColors.TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag(TAG_UPDATE_VERSIONS),
        )
    }
    LaunchedEffect(Unit) { requestSafely(buttonFocus) }
}

/** The percent and the bar while the size is known; how much has arrived in any case. */
@Composable
private fun DownloadProgress(state: UpdateState.Downloading) {
    val percent = state.percent
    val total = state.total
    val received = megabytes(state.received)
    val amount = if (percent != null && total != null) {
        stringResource(R.string.update_amount, received, megabytes(total))
    } else {
        stringResource(R.string.update_amount_unknown, received)
    }
    Column(Modifier.width(ZumrosDimens.UpdateProgressWidth)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (percent != null) Arrangement.SpaceBetween else Arrangement.Center,
            verticalAlignment = Alignment.Bottom,
        ) {
            if (percent != null) {
                Text(
                    text = stringResource(R.string.update_percent, percent),
                    style = ZumrosType.Title,
                    color = ZumrosColors.TextPrimary,
                    modifier = Modifier.testTag(TAG_UPDATE_PERCENT),
                )
            }
            Text(
                text = amount,
                style = ZumrosType.Label,
                color = ZumrosColors.TextSecondary,
                modifier = Modifier.testTag(TAG_UPDATE_AMOUNT),
            )
        }
        if (percent != null) {
            Spacer(Modifier.height(ZumrosDimens.SpaceS))
            ProgressBar(fraction = percent / PERCENT, modifier = Modifier.fillMaxWidth().testTag(TAG_UPDATE_PROGRESS))
        }
    }
}

/** What went wrong and what is kept, as a marked panel that stays until the viewer tries again. */
@Composable
private fun ErrorPanel(text: String) {
    Row(
        modifier = Modifier
            .testTag(TAG_UPDATE_ERROR)
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .background(ZumrosColors.ErrorContainer, ZumrosShapes.Card)
            .semantics(mergeDescendants = true) {},
    ) {
        Box(
            Modifier
                .width(ZumrosDimens.ErrorMarkWidth)
                .fillMaxHeight()
                .background(ZumrosColors.Error, ZumrosShapes.Card),
        )
        Text(
            text = text,
            style = ZumrosType.Body,
            color = ZumrosColors.TextPrimary,
            modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceM, vertical = ZumrosDimens.SpaceS),
        )
    }
}

@Composable
private fun title(state: UpdateState.Blocking): String = stringResource(
    when (state) {
        is UpdateState.Offered -> R.string.update_offered_title
        is UpdateState.Downloading -> R.string.update_downloading_title
        is UpdateState.Verifying -> R.string.update_verifying_title
        is UpdateState.Checking -> R.string.update_checking_title
        is UpdateState.AwaitingPermission -> R.string.update_permission_title
        is UpdateState.Installing -> R.string.update_installing_title
        is UpdateState.Failed -> when (state.problem) {
            UpdateProblem.DOWNLOAD -> R.string.update_download_failed_title
            UpdateProblem.VERIFICATION -> R.string.update_verification_failed_title
            UpdateProblem.PERMISSION -> R.string.update_permission_denied_title
            UpdateProblem.NOT_INSTALLED -> R.string.update_not_installed_title
            UpdateProblem.INSTALL_UNAVAILABLE -> R.string.update_unavailable_title
            UpdateProblem.CHECK -> R.string.update_check_failed_title
        }
    },
)

@Composable
private fun body(state: UpdateState.Blocking): String = when (state) {
    is UpdateState.Offered -> stringResource(R.string.update_offered_body, state.offer.versionName)
    is UpdateState.Downloading -> stringResource(R.string.update_downloading_body)
    is UpdateState.Verifying -> stringResource(R.string.update_verifying_body)
    is UpdateState.Checking -> stringResource(R.string.update_checking_body)
    is UpdateState.AwaitingPermission -> stringResource(R.string.update_permission_body)
    is UpdateState.Installing -> stringResource(R.string.update_installing_body)
    is UpdateState.Failed -> stringResource(
        when (state.problem) {
            UpdateProblem.DOWNLOAD -> R.string.update_download_failed_body
            UpdateProblem.VERIFICATION -> R.string.update_verification_failed_body
            UpdateProblem.PERMISSION -> R.string.update_permission_denied_body
            UpdateProblem.NOT_INSTALLED -> R.string.update_not_installed_body
            UpdateProblem.INSTALL_UNAVAILABLE -> R.string.update_unavailable_body
            UpdateProblem.CHECK -> R.string.update_check_failed_body
        },
    )
}

@Composable
private fun buttonText(state: UpdateState.Blocking): String = stringResource(
    when (state) {
        is UpdateState.Offered -> R.string.update_action_update
        is UpdateState.Downloading -> R.string.update_step_downloading
        is UpdateState.Verifying -> R.string.update_step_verifying
        is UpdateState.Checking -> R.string.update_step_checking
        is UpdateState.AwaitingPermission -> R.string.update_step_permission
        is UpdateState.Installing -> R.string.update_step_installing
        is UpdateState.Failed -> R.string.update_action_retry
    },
)

private const val PERCENT = 100f

private const val POSTPONE_HOURS = (UpdateFlow.POSTPONE_MS / (60 * 60 * 1000)).toInt()

const val TAG_UPDATE = "update"
const val TAG_UPDATE_TITLE = "update-title"
const val TAG_UPDATE_BUTTON = "update-button"
const val TAG_UPDATE_CONTINUE = "update-continue"
const val TAG_UPDATE_POSTPONE = "update-postpone"
const val TAG_UPDATE_ERROR = "update-error"
const val TAG_UPDATE_PERCENT = "update-percent"
const val TAG_UPDATE_AMOUNT = "update-amount"
const val TAG_UPDATE_PROGRESS = "update-progress"
const val TAG_UPDATE_VERSIONS = "update-versions"
