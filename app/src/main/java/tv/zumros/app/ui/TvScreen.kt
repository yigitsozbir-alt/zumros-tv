package tv.zumros.app.ui

import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlin.math.abs
import kotlinx.coroutines.delay
import tv.zumros.app.R
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.ui.account.ConnectionScreen
import tv.zumros.app.ui.account.PairingScreen
import tv.zumros.app.ui.account.SignInScreen
import tv.zumros.app.ui.account.SourcesScreen
import tv.zumros.app.ui.brand.BrandMark
import tv.zumros.app.ui.brand.BrandMarkSize
import tv.zumros.app.ui.channels.ChannelListOverlay
import tv.zumros.app.ui.components.Clock
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.player.BufferingIndicator
import tv.zumros.app.ui.player.InfoBanner
import tv.zumros.app.ui.player.PlaybackErrorPanel
import tv.zumros.app.ui.player.RecoveryIndicator
import tv.zumros.app.ui.player.UnstableConnectionNotice
import tv.zumros.app.ui.player.VideoSurface
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes

/**
 * Video at the bottom, overlays above it. The video surface stays in place whatever
 * overlay is shown, so browsing never interrupts the decoder pipeline.
 *
 * [layout] decides how the screen is used. On a TV it is driven with the remote and the video
 * fills the screen. A phone is touched: a tap on the video opens or closes the channel list and a
 * vertical swipe changes channel. Held upright, its video sits on top at 16:9 with the channel
 * named below it, and the list opens below the video instead of over it.
 */
@Composable
fun TvScreen(
    state: TvUiState,
    actions: TvActions,
    onAttachSurface: (SurfaceView) -> Unit,
    onDetachSurface: (SurfaceView) -> Unit,
    modifier: Modifier = Modifier,
    layout: ScreenLayout = rememberScreenLayout(),
    debugOverlay: @Composable (Modifier) -> Unit = {},
) {
    val playerFocus = remember { FocusRequester() }
    val consumedPresses = remember { mutableSetOf<Key>() }
    val playerCanFocus = state.overlay == Overlay.NONE && state.playbackError == null
    val failure = state.playback.status as? PlaybackStatus.Failed
    // Upright, the list opens below the video, which stays in view with its indicators.
    val videoInView = state.overlay == Overlay.NONE || (layout.compact && state.overlay == Overlay.CHANNEL_LIST)
    val margins = Modifier.padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical)
    val overlayNow = rememberUpdatedState(state.overlay)
    // The logo and the clock come and go with the banner. An upright phone shows neither.
    val topBarShown = !layout.compact && state.showBanner
    val belowClock = if (topBarShown) Modifier.padding(top = ZumrosDimens.ClockClearance) else Modifier

    KeepScreenOnWhilePlaying(state.playback.status)

    CompositionLocalProvider(LocalScreenLayout provides layout) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .then(if (layout.touch) Modifier.windowInsetsPadding(PhoneBars) else Modifier)
                .onPreviewKeyEvent { event -> handleRemoteKey(event, state, actions, consumedPresses) },
        ) {
            Box(
                if (layout.compact) {
                    Modifier.fillMaxWidth().aspectRatio(ZumrosDimens.COMPACT_VIDEO_ASPECT)
                } else {
                    Modifier.fillMaxSize()
                },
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
                        .then(if (layout.touch) Modifier.videoGestures(overlayNow, actions) else Modifier)
                        .focusRequester(playerFocus)
                        .focusProperties { canFocus = playerCanFocus }
                        .focusable(),
                )

                if (videoInView) {
                    when {
                        failure != null -> if (!layout.compact) {
                            PlaybackErrorPanel(
                                error = failure.error,
                                triedAddresses = failure.triedAddresses,
                                channel = state.tuned,
                                canSkip = state.channels.size > 1,
                                onRetry = actions::onRetry,
                                onNextChannel = actions::onNextChannel,
                                onChannelList = actions::onOpenChannelList,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }

                        state.playback.recovering -> RecoveryIndicator(
                            address = state.playback.address,
                            addresses = state.playback.addresses,
                            modifier = Modifier.align(Alignment.Center),
                        )

                        state.playback.status == PlaybackStatus.Buffering ->
                            BufferingIndicator(Modifier.align(Alignment.Center))
                    }
                    if (failure == null && !state.playback.recovering && state.playback.unstable) {
                        UnstableConnectionNotice(Modifier.align(Alignment.TopEnd).then(margins).then(belowClock))
                    }
                }
            }

            if (layout.compact) {
                Column(Modifier.fillMaxSize()) {
                    Spacer(Modifier.fillMaxWidth().aspectRatio(ZumrosDimens.COMPACT_VIDEO_ASPECT))
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (state.overlay) {
                            Overlay.NONE -> BelowVideo(state, failure, actions, margins)
                            Overlay.CHANNEL_LIST -> ChannelListOverlay(
                                guide = state.guide,
                                playingKey = state.playingKey,
                                notice = state.notice,
                                canRefresh = state.canRefresh,
                                refreshing = state.refreshing,
                                actions = actions,
                            )

                            Overlay.SIGN_IN, Overlay.SOURCES -> Unit
                        }
                    }
                }
            } else {
                val tuned = state.tuned
                if (topBarShown && tuned != null) {
                    TopBar(Modifier.align(Alignment.TopCenter).then(margins))
                    InfoBanner(
                        channel = tuned,
                        loading = state.playback.status == PlaybackStatus.Preparing,
                        testMode = state.testMode,
                        modifier = Modifier.align(Alignment.BottomCenter).then(margins),
                    )
                }
                if (state.overlay == Overlay.CHANNEL_LIST) {
                    ChannelListOverlay(
                        guide = state.guide,
                        playingKey = state.playingKey,
                        notice = state.notice,
                        canRefresh = state.canRefresh,
                        refreshing = state.refreshing,
                        actions = actions,
                    )
                    // Drawn after the list, over the video beside it. The editor panel reaches
                    // furthest right, close to this corner, so the clock waits while it is open.
                    val editor = state.guide.editor
                    if (editor == null || editor is ChannelEditor.Moving) {
                        Clock(Modifier.align(Alignment.TopEnd).then(margins))
                    }
                }
            }

            when {
                state.showConnectionProblem -> ConnectionScreen(onCheckConnection = actions::onCheckConnection)
                state.overlay == Overlay.SIGN_IN -> if (state.startupComplete) {
                    if (state.pairingOnly) {
                        PairingScreen(status = state.pairing, signedOutByServer = state.signIn.signedOutByServer, actions = actions)
                    } else {
                        SignInScreen(form = state.signIn, testModeAvailable = state.testModeAvailable, actions = actions)
                    }
                }

                state.overlay == Overlay.SOURCES -> if (state.startupComplete) {
                    SourcesScreen(
                        account = state.account,
                        sources = state.sources,
                        activeSourceId = state.activeSourceId,
                        status = state.sourceStatus,
                        deviceCode = state.deviceCode,
                        checking = state.refreshing,
                        actions = actions,
                    )
                }
            }

            state.welcome?.let { name ->
                WelcomeNotice(name, Modifier.align(Alignment.TopCenter).then(margins))
            }

            debugOverlay(Modifier.align(Alignment.TopEnd).then(margins).then(belowClock))
        }
    }

    LaunchedEffect(playerCanFocus) {
        if (playerCanFocus) playerFocus.requestFocus()
    }
    LaunchedEffect(state.welcome) {
        if (state.welcome != null) {
            delay(WELCOME_VISIBLE_MS)
            actions.onWelcomeShown()
        }
    }
}

/** The logo and the clock over the video while the banner is shown. It never takes focus. */
@Composable
private fun TopBar(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().testTag(TAG_TOP_BAR),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        BrandMark(size = BrandMarkSize.Small)
        Clock()
    }
}

/** Greets the account by name for a few seconds; it never takes focus, so keys keep working. */
@Composable
private fun WelcomeNotice(name: String, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.welcome, name),
        style = MaterialTheme.typography.titleMedium,
        color = ZumrosColors.TextPrimary,
        modifier = modifier
            .testTag(TAG_WELCOME)
            .background(ZumrosColors.Scrim, ZumrosShapes.Panel)
            .padding(horizontal = ZumrosDimens.SpaceL, vertical = ZumrosDimens.SpaceM),
    )
}

/** Upright on a phone, below the video: the channel and how to reach the others, or what went wrong. */
@Composable
private fun BelowVideo(state: TvUiState, failure: PlaybackStatus.Failed?, actions: TvActions, margins: Modifier) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .then(margins),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
    ) {
        val tuned = state.tuned
        if (failure != null) {
            PlaybackErrorPanel(
                error = failure.error,
                triedAddresses = failure.triedAddresses,
                channel = tuned,
                canSkip = state.channels.size > 1,
                onRetry = actions::onRetry,
                onNextChannel = actions::onNextChannel,
                // The Channels button below already opens the list.
                onChannelList = null,
            )
        } else if (tuned != null) {
            InfoBanner(
                channel = tuned,
                loading = state.playback.status == PlaybackStatus.Preparing,
                testMode = state.testMode,
            )
            Text(
                text = stringResource(R.string.banner_hint_touch),
                style = MaterialTheme.typography.bodyMedium,
                color = ZumrosColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
        }
        ZumrosButton(
            text = stringResource(R.string.banner_channels),
            onClick = actions::onOpenChannelList,
            primary = tuned == null,
            modifier = Modifier.testTag(TAG_OPEN_CHANNELS),
        )
    }
}

/**
 * Touch on the video: a tap opens the channel list, or closes it (and whatever panel is open
 * in it) when it is open; a vertical swipe over the bare video changes channel, up for the next.
 */
private fun Modifier.videoGestures(overlay: State<Overlay>, actions: TvActions): Modifier =
    pointerInput(actions) {
        detectTapGestures(
            onTap = {
                when (overlay.value) {
                    Overlay.NONE -> actions.onOpenChannelList()
                    Overlay.CHANNEL_LIST -> actions.onBack()
                    Overlay.SIGN_IN, Overlay.SOURCES -> Unit
                }
            },
        )
    }.pointerInput(actions) {
        val threshold = ZumrosDimens.ChannelSwipeDistance.toPx()
        var travelled = 0f
        detectVerticalDragGestures(
            onDragStart = { travelled = 0f },
            onDragEnd = {
                if (overlay.value == Overlay.NONE && abs(travelled) >= threshold) {
                    actions.onChannelStep(if (travelled < 0f) +1 else -1)
                }
            },
            onVerticalDrag = { change, amount ->
                change.consume()
                travelled += amount
            },
        )
    }

private val PhoneBars: WindowInsets
    @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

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
const val TAG_TOP_BAR = "top-bar"
const val TAG_WELCOME = "welcome"
const val WELCOME_VISIBLE_MS = 4_000L
const val TAG_OPEN_CHANNELS = "open-channels"
