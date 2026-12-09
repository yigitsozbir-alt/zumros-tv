package tv.zumros.app.ui

import android.view.SurfaceView
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.ui.channels.ChannelListOverlay
import tv.zumros.app.ui.importer.ImportScreen
import tv.zumros.app.ui.player.BufferingIndicator
import tv.zumros.app.ui.player.InfoBanner
import tv.zumros.app.ui.player.PlaybackErrorPanel
import tv.zumros.app.ui.player.RecoveryIndicator
import tv.zumros.app.ui.player.UnstableConnectionNotice
import tv.zumros.app.ui.player.VideoSurface
import tv.zumros.app.ui.theme.ZumrosDimens

/**
 * Video at the bottom, overlays above it. The video surface stays in place whatever
 * overlay is shown, so browsing never interrupts the decoder pipeline.
 */
@Composable
fun TvScreen(
    state: TvUiState,
    actions: TvActions,
    onAttachSurface: (SurfaceView) -> Unit,
    onDetachSurface: (SurfaceView) -> Unit,
    modifier: Modifier = Modifier,
    debugOverlay: @Composable (Modifier) -> Unit = {},
) {
    val playerFocus = remember { FocusRequester() }
    val consumedPresses = remember { mutableSetOf<Key>() }
    val playerCanFocus = state.overlay == Overlay.NONE && state.playbackError == null

    KeepScreenOnWhilePlaying(state.playback.status)

    Box(
        modifier = modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event -> handleRemoteKey(event, state, actions, consumedPresses) },
    ) {
        VideoSurface(
            aspectRatio = state.playback.videoAspectRatio,
            onAttach = onAttachSurface,
            onDetach = onDetachSurface,
        )
        // Holds focus while nothing else does, so remote keys reach the handler above.
        Box(
            Modifier
                .fillMaxSize()
                .testTag(TAG_PLAYER)
                .focusRequester(playerFocus)
                .focusProperties { canFocus = playerCanFocus }
                .focusable(),
        )

        if (state.overlay == Overlay.NONE) {
            val failure = state.playback.status as? PlaybackStatus.Failed
            when {
                failure != null -> PlaybackErrorPanel(
                    error = failure.error,
                    triedAddresses = failure.triedAddresses,
                    channel = state.tuned,
                    canSkip = state.channels.size > 1,
                    onRetry = actions::onRetry,
                    onNextChannel = actions::onNextChannel,
                    modifier = Modifier.align(Alignment.Center),
                )

                state.playback.recovering -> RecoveryIndicator(
                    address = state.playback.address,
                    addresses = state.playback.addresses,
                    modifier = Modifier.align(Alignment.Center),
                )

                state.playback.status == PlaybackStatus.Buffering ->
                    BufferingIndicator(Modifier.align(Alignment.Center))
            }
            if (failure == null && !state.playback.recovering && state.playback.unstable) {
                UnstableConnectionNotice(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(horizontal = ZumrosDimens.SafeHorizontal, vertical = ZumrosDimens.SafeVertical),
                )
            }
            val tuned = state.tuned
            if (state.showBanner && tuned != null) {
                InfoBanner(
                    channel = tuned,
                    loading = state.playback.status == PlaybackStatus.Preparing,
                    testMode = state.testMode,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = ZumrosDimens.SafeHorizontal, vertical = ZumrosDimens.SafeVertical),
                )
            }
        }

        when (state.overlay) {
            Overlay.CHANNEL_LIST -> ChannelListOverlay(
                guide = state.guide,
                playingKey = state.playingKey,
                notice = state.notice,
                canRefresh = state.canRefresh,
                refreshing = state.refreshing,
                actions = actions,
            )

            Overlay.IMPORT -> if (state.startupComplete) {
                ImportScreen(
                    url = state.importUrl,
                    status = state.importStatus,
                    testModeAvailable = state.testModeAvailable,
                    form = state.sourceForm,
                    xtream = state.xtream,
                    onUrlChange = actions::onImportUrlChanged,
                    onSubmit = actions::onImportSubmit,
                    onUseTestChannels = actions::onUseTestChannels,
                    onFormSelected = actions::onSourceFormSelected,
                    onXtreamServerChange = actions::onXtreamServerChanged,
                    onXtreamUsernameChange = actions::onXtreamUsernameChanged,
                    onXtreamPasswordChange = actions::onXtreamPasswordChanged,
                    onXtreamSubmit = actions::onXtreamSubmit,
                )
            }

            Overlay.NONE -> Unit
        }

        debugOverlay(
            Modifier
                .align(Alignment.TopEnd)
                .padding(horizontal = ZumrosDimens.SafeHorizontal, vertical = ZumrosDimens.SafeVertical),
        )
    }

    LaunchedEffect(playerCanFocus) {
        if (playerCanFocus) playerFocus.requestFocus()
    }
}

@Composable
private fun KeepScreenOnWhilePlaying(status: PlaybackStatus) {
    val view = LocalView.current
    val keepOn = status == PlaybackStatus.Playing || status == PlaybackStatus.Buffering
    DisposableEffect(view, keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * Remote keys over full-screen video.
 *
 * The rest of a press whose KEY_DOWN was handled here (its repeats and its KEY_UP) is consumed
 * too, whatever is on screen by then. A press can open an overlay, and the UI often recomposes
 * before the release arrives. tv-material controls click on KEY_UP even without having seen the
 * KEY_DOWN, so a stray release would activate whatever the new overlay focused. [consumedPresses]
 * remembers those presses, because the state drawn last can no longer tell.
 */
private fun handleRemoteKey(
    event: KeyEvent,
    state: TvUiState,
    actions: TvActions,
    consumedPresses: MutableSet<Key>,
): Boolean {
    val down = event.type == KeyEventType.KeyDown
    if (event.type == KeyEventType.KeyUp && consumedPresses.remove(event.key)) return true
    if (down && event.nativeKeyEvent.repeatCount == 0) consumedPresses -= event.key
    val handled = handleVideoKey(event, state, actions)
    if (handled && down) consumedPresses += event.key
    return handled || (down && event.key in consumedPresses)
}

/** Held keys repeat KEY_DOWN; the banner follows each one while loading waits for presses to settle. */
private fun handleVideoKey(event: KeyEvent, state: TvUiState, actions: TvActions): Boolean {
    if (state.overlay != Overlay.NONE) return false
    val down = event.type == KeyEventType.KeyDown
    val errorShown = state.playbackError != null
    return when (event.key) {
        Key.DirectionUp, Key.ChannelUp -> {
            if (down) actions.onChannelStep(+1)
            true
        }

        Key.DirectionDown, Key.ChannelDown -> {
            if (down) actions.onChannelStep(-1)
            true
        }

        Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Menu -> {
            if (errorShown && event.key != Key.Menu) return false
            if (down && event.nativeKeyEvent.repeatCount == 0) actions.onOpenChannelList()
            true
        }

        Key.DirectionLeft, Key.DirectionRight -> {
            if (errorShown) return false
            if (down) actions.onShowInfo()
            true
        }

        Key.Info -> {
            if (down) actions.onShowInfo()
            true
        }

        else -> false
    }
}

const val TAG_PLAYER = "player"
