package tv.zumros.app.ui.account

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.AccountInfo
import tv.zumros.app.ui.DeviceCode
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.SourceItem
import tv.zumros.app.ui.SourceStatus
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.components.ActionRow
import tv.zumros.app.ui.components.FocusCard
import tv.zumros.app.ui.components.LoadingIndicator
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.blockTouchesBelow
import tv.zumros.app.ui.components.requestSafely
import tv.zumros.app.ui.playlistErrorText
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType

/**
 * The account's sources, as the administrator shared them, and the account's own actions, on a
 * screen of its own in the shape of the settings: what it is at the left, its rows beside it.
 * Also where the app explains why nothing plays: no source shared yet, the source removed, or
 * its channels not loading. The stream underneath is not touched.
 */
@Composable
fun SourcesScreen(
    account: AccountInfo?,
    sources: List<SourceItem>,
    activeSourceId: String?,
    status: SourceStatus?,
    deviceCode: DeviceCode?,
    checking: Boolean,
    actions: TvActions,
    modifier: Modifier = Modifier,
) {
    var confirmingSignOut by rememberSaveable { mutableStateOf(false) }
    var askedToSignOut by remember { mutableStateOf(false) }
    val layout = LocalScreenLayout.current
    val firstFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val signOutFocus = remember { FocusRequester() }
    val focusedSource = (sources.find { it.id == activeSourceId } ?: sources.firstOrNull())?.id

    BackHandler(enabled = confirmingSignOut) { confirmingSignOut = false }

    val header: @Composable () -> Unit = {
        Text(
            text = stringResource(R.string.sources_title),
            style = ZumrosType.Display,
            color = ZumrosColors.TextPrimary,
            modifier = Modifier.semantics { heading() },
        )
        if (account != null) {
            Spacer(Modifier.height(ZumrosDimens.SpaceS))
            Text(
                text = stringResource(
                    if (account.admin) R.string.sources_account_admin else R.string.sources_account,
                    account.displayName,
                ),
                style = ZumrosType.Body,
                color = ZumrosColors.TextSecondary,
                modifier = Modifier.testTag(TAG_SOURCES_ACCOUNT),
            )
        }
    }
    val rows: @Composable ColumnScope.() -> Unit = {
        SourceStatusBlock(status)
        sources.forEach { source ->
            key(source.id) {
                SourceRow(
                    source = source,
                    playing = source.id == activeSourceId,
                    onClick = { actions.onSourceSelected(source.id) },
                    modifier = if (source.id == focusedSource) Modifier.focusRequester(firstFocus) else Modifier,
                )
            }
        }
        if (confirmingSignOut) {
            SignOutQuestion(
                cancelFocus = cancelFocus,
                onCancel = { confirmingSignOut = false },
                onConfirm = {
                    confirmingSignOut = false
                    actions.onSignOut()
                },
            )
        } else {
            if (account != null) GroupHeading(stringResource(R.string.sources_account_heading))
            ActionRow(
                text = stringResource(if (checking) R.string.sources_checking else R.string.sources_check_again),
                onClick = actions::onSyncNow,
                minHeight = ZumrosDimens.SettingsRowHeight,
                modifier = (if (focusedSource == null) Modifier.focusRequester(firstFocus) else Modifier)
                    .testTag(TAG_SOURCES_CHECK_AGAIN),
            )
            if (account != null) {
                // It keeps focus while the code is on its way; a second press then asks nothing.
                ActionRow(
                    text = stringResource(R.string.sources_device_code),
                    onClick = { if (deviceCode != DeviceCode.Loading) actions.onCreateDeviceCode() },
                    minHeight = ZumrosDimens.SettingsRowHeight,
                    modifier = Modifier.testTag(TAG_SOURCES_DEVICE_CODE),
                )
                DeviceCodeBlock(deviceCode)
                ActionRow(
                    text = stringResource(R.string.sources_sign_out),
                    onClick = { confirmingSignOut = true },
                    minHeight = ZumrosDimens.SettingsRowHeight,
                    modifier = Modifier.focusRequester(signOutFocus).testTag(TAG_SOURCES_SIGN_OUT),
                )
            }
        }
    }

    Box(
        modifier = modifier
            .testTag(TAG_SOURCES_SCREEN)
            .fillMaxSize()
            .blockTouchesBelow()
            .background(ZumrosColors.Background)
            .then(if (layout.touch) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier),
    ) {
        if (layout.compact) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical),
                verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
            ) {
                Column { header() }
                rows()
            }
        } else {
            val inset = if (layout.touch) layout.marginHorizontal else ZumrosDimens.SettingsInsetHorizontal
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(
                        start = inset,
                        end = inset,
                        top = if (layout.touch) layout.marginVertical else ZumrosDimens.SettingsInsetTop,
                        bottom = layout.marginVertical,
                    ),
            ) {
                Column(Modifier.width(ZumrosDimens.SettingsNavWidth).padding(horizontal = ZumrosDimens.SpaceS)) { header() }
                Spacer(Modifier.width(ZumrosDimens.SettingsPaneGap))
                Column(
                    modifier = Modifier
                        .widthIn(max = ZumrosDimens.SettingsPaneWidth)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        // Room for the focused row's border and slight growth at the top and bottom.
                        .padding(vertical = ZumrosDimens.SpaceXs),
                    verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
                    content = rows,
                )
            }
        }
    }

    LaunchedEffect(focusedSource) { if (!confirmingSignOut) requestSafely(firstFocus) }
    // Cancel first while asking: a stray OK must not sign the device out. Afterwards focus is
    // back on the row that asked.
    LaunchedEffect(confirmingSignOut) {
        when {
            confirmingSignOut -> {
                askedToSignOut = true
                requestSafely(cancelFocus)
            }

            askedToSignOut -> requestSafely(signOutFocus)
        }
    }
}

@Composable
private fun GroupHeading(text: String) {
    Text(
        text = text,
        style = ZumrosType.Label,
        color = ZumrosColors.TextSecondary,
        modifier = Modifier
            .padding(start = ZumrosDimens.SpaceL, top = ZumrosDimens.SpaceS)
            .semantics { heading() },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SignOutQuestion(cancelFocus: FocusRequester, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Text(
        text = stringResource(R.string.sources_sign_out_question),
        style = ZumrosType.Body,
        color = ZumrosColors.TextPrimary,
        modifier = Modifier.padding(top = ZumrosDimens.SpaceS),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
    ) {
        ZumrosButton(
            text = stringResource(R.string.sources_sign_out_cancel),
            onClick = onCancel,
            modifier = Modifier.focusRequester(cancelFocus).testTag(TAG_SOURCES_SIGN_OUT_CANCEL),
        )
        ZumrosButton(
            text = stringResource(R.string.sources_sign_out_confirm),
            onClick = onConfirm,
            primary = true,
            modifier = Modifier.testTag(TAG_SOURCES_SIGN_OUT_CONFIRM),
        )
    }
}

@Composable
private fun SourceStatusBlock(status: SourceStatus?) {
    when (status) {
        null -> Unit
        SourceStatus.Loading -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
            modifier = Modifier
                .heightIn(min = ZumrosDimens.SettingsNavItemHeight)
                .testTag(TAG_SOURCES_STATUS)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            LoadingIndicator(size = ZumrosDimens.ProgressSizeSmall, strokeWidth = ZumrosDimens.ProgressStrokeSmall)
            Text(text = stringResource(R.string.sources_loading), style = ZumrosType.Body, color = ZumrosColors.TextSecondary)
        }

        SourceStatus.Empty -> Column(
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
            modifier = Modifier.testTag(TAG_SOURCES_STATUS),
        ) {
            Text(text = stringResource(R.string.sources_empty_title), style = ZumrosType.Title, color = ZumrosColors.TextPrimary)
            Text(text = stringResource(R.string.sources_empty_body), style = ZumrosType.Body, color = ZumrosColors.TextSecondary)
        }

        is SourceStatus.Failed -> Text(
            text = playlistErrorText(status.error),
            style = ZumrosType.Body,
            color = ZumrosColors.Error,
            modifier = Modifier.testTag(TAG_SOURCES_STATUS).semantics { liveRegion = LiveRegionMode.Polite },
        )

        is SourceStatus.Removed -> Text(
            text = status.name?.let { stringResource(R.string.sources_removed, it) }
                ?: stringResource(R.string.sources_removed_untitled),
            style = ZumrosType.Body,
            color = ZumrosColors.TextPrimary,
            modifier = Modifier.testTag(TAG_SOURCES_STATUS),
        )
    }
}

/** The one-time code for another device, under the row that asked for it. */
@Composable
private fun DeviceCodeBlock(code: DeviceCode?) {
    val inset = Modifier.padding(horizontal = ZumrosDimens.SpaceL)
    when (code) {
        null -> Unit
        DeviceCode.Loading -> Text(
            text = stringResource(R.string.sources_device_code_loading),
            style = ZumrosType.Body,
            color = ZumrosColors.TextSecondary,
            modifier = inset,
        )

        is DeviceCode.Shown -> Column(
            modifier = inset.semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXs),
        ) {
            Text(
                text = stringResource(R.string.sources_device_code_shown, code.code),
                style = ZumrosType.Title,
                color = ZumrosColors.AccentSoft,
                modifier = Modifier.testTag(TAG_SOURCES_DEVICE_CODE_VALUE),
            )
            Text(
                text = stringResource(R.string.sources_device_code_note),
                style = ZumrosType.Caption,
                color = ZumrosColors.TextSecondary,
            )
        }

        DeviceCode.Failed -> Text(
            text = stringResource(R.string.sources_device_code_failed),
            style = ZumrosType.Body,
            color = ZumrosColors.Error,
            modifier = inset,
        )
    }
}

/** The playing source has the rose-gold bar and label; focus has the border and the lighter fill. */
@Composable
private fun SourceRow(source: SourceItem, playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val playingLabel = stringResource(R.string.sources_playing)
    FocusCard(
        onClick = onClick,
        container = ZumrosColors.SurfaceRaised,
        modifier = modifier
            .fillMaxWidth()
            .testTag(sourceTag(source.id))
            .semantics {
                selected = playing
                if (playing) stateDescription = playingLabel
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = ZumrosDimens.SettingsRowHeight)
                .padding(end = ZumrosDimens.SpaceL),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(ZumrosDimens.SpaceL), contentAlignment = Alignment.Center) {
                if (playing) {
                    Box(
                        Modifier
                            .width(ZumrosDimens.PlayingMarkerWidth)
                            .height(ZumrosDimens.SpaceL)
                            .background(ZumrosColors.Accent, ZumrosShapes.Marker),
                    )
                }
            }
            Text(
                text = source.name,
                style = ZumrosType.Label,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(vertical = ZumrosDimens.SpaceS),
            )
            if (playing) {
                Text(
                    text = playingLabel,
                    style = ZumrosType.Label,
                    color = ZumrosColors.Accent,
                    maxLines = 1,
                    modifier = Modifier.padding(start = ZumrosDimens.SpaceM),
                )
            }
        }
    }
}

fun sourceTag(id: String) = "source-$id"

const val TAG_SOURCES_SCREEN = "sources-screen"
const val TAG_SOURCES_ACCOUNT = "sources-account"
const val TAG_SOURCES_STATUS = "sources-status"
const val TAG_SOURCES_CHECK_AGAIN = "sources-check-again"
const val TAG_SOURCES_DEVICE_CODE = "sources-device-code"
const val TAG_SOURCES_DEVICE_CODE_VALUE = "sources-device-code-value"
const val TAG_SOURCES_SIGN_OUT = "sources-sign-out"
const val TAG_SOURCES_SIGN_OUT_CANCEL = "sources-sign-out-cancel"
const val TAG_SOURCES_SIGN_OUT_CONFIRM = "sources-sign-out-confirm"
