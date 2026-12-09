package tv.zumros.app.ui.account

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.AccountInfo
import tv.zumros.app.ui.DeviceCode
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.SourceItem
import tv.zumros.app.ui.SourceStatus
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.components.LoadingIndicator
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.blockTouchesBelow
import tv.zumros.app.ui.components.tapToClick
import tv.zumros.app.ui.playlistErrorText
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes

/**
 * The account's sources, as the administrator shared them, and the account's own actions. Drawn
 * over the video, which keeps playing behind it. Also where the app explains why nothing plays:
 * no source shared yet, the source removed, or its channels not loading.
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
    val layout = LocalScreenLayout.current
    val firstFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val focusedSource = (sources.find { it.id == activeSourceId } ?: sources.firstOrNull())?.id

    BackHandler(enabled = confirmingSignOut) { confirmingSignOut = false }

    Box(
        modifier = modifier
            .testTag(TAG_SOURCES_SCREEN)
            .fillMaxSize()
            .blockTouchesBelow()
            .background(ZumrosColors.Scrim)
            .then(if (layout.touch) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
            .padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = ZumrosDimens.FormContentWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
        ) {
            Text(
                text = stringResource(R.string.sources_title),
                style = MaterialTheme.typography.headlineMedium,
                color = ZumrosColors.TextPrimary,
            )
            if (account != null) {
                Text(
                    text = stringResource(
                        if (account.admin) R.string.sources_account_admin else R.string.sources_account,
                        account.displayName,
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = ZumrosColors.TextSecondary,
                    modifier = Modifier.testTag(TAG_SOURCES_ACCOUNT),
                )
            }
            SourceStatusBlock(status)
            Column(verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXs)) {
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
            }
            if (confirmingSignOut) {
                Text(
                    text = stringResource(R.string.sources_sign_out_question),
                    style = MaterialTheme.typography.bodyLarge,
                    color = ZumrosColors.TextPrimary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
                    verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
                ) {
                    ZumrosButton(
                        text = stringResource(R.string.sources_sign_out_cancel),
                        onClick = { confirmingSignOut = false },
                        modifier = Modifier.focusRequester(cancelFocus).testTag(TAG_SOURCES_SIGN_OUT_CANCEL),
                    )
                    ZumrosButton(
                        text = stringResource(R.string.sources_sign_out_confirm),
                        onClick = {
                            confirmingSignOut = false
                            actions.onSignOut()
                        },
                        primary = true,
                        modifier = Modifier.testTag(TAG_SOURCES_SIGN_OUT_CONFIRM),
                    )
                }
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
                    verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
                ) {
                    ZumrosButton(
                        text = stringResource(if (checking) R.string.sources_checking else R.string.sources_check_again),
                        onClick = actions::onSyncNow,
                        primary = sources.isEmpty(),
                        modifier = (if (focusedSource == null) Modifier.focusRequester(firstFocus) else Modifier)
                            .testTag(TAG_SOURCES_CHECK_AGAIN),
                    )
                    if (account != null) {
                        ZumrosButton(
                            text = stringResource(R.string.sources_device_code),
                            onClick = actions::onCreateDeviceCode,
                            enabled = deviceCode != DeviceCode.Loading,
                            modifier = Modifier.testTag(TAG_SOURCES_DEVICE_CODE),
                        )
                        ZumrosButton(
                            text = stringResource(R.string.sources_sign_out),
                            onClick = { confirmingSignOut = true },
                            modifier = Modifier.testTag(TAG_SOURCES_SIGN_OUT),
                        )
                    }
                }
                DeviceCodeBlock(deviceCode)
            }
        }
    }
    // Cancel first while asking: a stray OK must not sign the device out.
    LaunchedEffect(focusedSource, confirmingSignOut) {
        if (confirmingSignOut) cancelFocus.requestFocus() else firstFocus.requestFocus()
    }
}

@Composable
private fun SourceStatusBlock(status: SourceStatus?) {
    when (status) {
        null -> Unit
        SourceStatus.Loading -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
            modifier = Modifier.testTag(TAG_SOURCES_STATUS),
        ) {
            LoadingIndicator(size = ZumrosDimens.ProgressSizeSmall, strokeWidth = ZumrosDimens.ProgressStrokeSmall)
            Text(
                text = stringResource(R.string.sources_loading),
                style = MaterialTheme.typography.bodyLarge,
                color = ZumrosColors.TextSecondary,
            )
        }

        SourceStatus.Empty -> Column(
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXs),
            modifier = Modifier.testTag(TAG_SOURCES_STATUS),
        ) {
            Text(
                text = stringResource(R.string.sources_empty_title),
                style = MaterialTheme.typography.titleLarge,
                color = ZumrosColors.TextPrimary,
            )
            Text(
                text = stringResource(R.string.sources_empty_body),
                style = MaterialTheme.typography.bodyLarge,
                color = ZumrosColors.TextSecondary,
            )
        }

        is SourceStatus.Failed -> Text(
            text = playlistErrorText(status.error),
            style = MaterialTheme.typography.bodyLarge,
            color = ZumrosColors.Error,
            modifier = Modifier.testTag(TAG_SOURCES_STATUS),
        )

        is SourceStatus.Removed -> Text(
            text = status.name?.let { stringResource(R.string.sources_removed, it) }
                ?: stringResource(R.string.sources_removed_untitled),
            style = MaterialTheme.typography.bodyLarge,
            color = ZumrosColors.TextPrimary,
            modifier = Modifier.testTag(TAG_SOURCES_STATUS),
        )
    }
}

@Composable
private fun DeviceCodeBlock(code: DeviceCode?) {
    when (code) {
        null -> Unit
        DeviceCode.Loading -> Text(
            text = stringResource(R.string.sources_device_code_loading),
            style = MaterialTheme.typography.bodyLarge,
            color = ZumrosColors.TextSecondary,
        )

        is DeviceCode.Shown -> Column(verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXs)) {
            Text(
                text = stringResource(R.string.sources_device_code_shown, code.code),
                style = MaterialTheme.typography.headlineMedium,
                color = ZumrosColors.TextPrimary,
                modifier = Modifier.testTag(TAG_SOURCES_DEVICE_CODE_VALUE),
            )
            Text(
                text = stringResource(R.string.sources_device_code_note),
                style = MaterialTheme.typography.bodySmall,
                color = ZumrosColors.TextSecondary,
            )
        }

        DeviceCode.Failed -> Text(
            text = stringResource(R.string.sources_device_code_failed),
            style = MaterialTheme.typography.bodyLarge,
            color = ZumrosColors.Error,
        )
    }
}

/** The playing source has the accent bar and label; focus has the border. */
@Composable
private fun SourceRow(source: SourceItem, playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val playingLabel = stringResource(R.string.sources_playing)
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier
            .tapToClick(interactionSource, onClick = onClick)
            .fillMaxWidth()
            .testTag(sourceTag(source.id))
            .semantics {
                selected = playing
                if (playing) stateDescription = playingLabel
            },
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
            modifier = Modifier.padding(ZumrosDimens.SpaceS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(ZumrosDimens.PlayingMarkerWidth)
                    .height(ZumrosDimens.PlayingMarkerHeight)
                    .background(if (playing) ZumrosColors.Accent else ZumrosColors.Transparent, ZumrosShapes.Panel),
            )
            Text(
                text = source.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = ZumrosDimens.SpaceS),
            )
            if (playing) {
                Text(
                    text = playingLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = ZumrosColors.Accent,
                    modifier = Modifier.padding(start = ZumrosDimens.SpaceS),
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
