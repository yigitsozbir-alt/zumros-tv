package tv.zumros.app.ui

import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.Text
import kotlin.math.abs
import kotlinx.coroutines.delay
import tv.zumros.app.R
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.data.settings.AspectMode
import tv.zumros.app.ui.account.ConnectionScreen
import tv.zumros.app.ui.account.PairingScreen
import tv.zumros.app.ui.account.SignInScreen
import tv.zumros.app.ui.account.SourcesScreen
import tv.zumros.app.ui.channels.ChannelBrowser
import tv.zumros.app.ui.channels.WatchEntry
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.player.BufferingIndicator
import tv.zumros.app.ui.player.InfoBanner
import tv.zumros.app.ui.player.PlaybackErrorPanel
import tv.zumros.app.ui.player.PlayerTopBar
import tv.zumros.app.ui.player.RecoveryIndicator
import tv.zumros.app.ui.player.UnstableConnectionNotice
import tv.zumros.app.ui.player.VideoSurface
import tv.zumros.app.ui.player.topBarShown
import tv.zumros.app.ui.settings.SettingsScreen
import tv.zumros.app.ui.theme.RosePalette
import tv.zumros.app.ui.theme.WatchPalette
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosTheme
import tv.zumros.app.ui.theme.ZumrosType
import tv.zumros.app.ui.watch.WatchLayer
import tv.zumros.app.ui.watch.WatchSide
import tv.zumros.app.ui.watch.WatchUiState
import tv.zumros.app.ui.watch.placeText

/**
 * Video at the bottom, everything else in layers above it. The video surface stays in place
 * whatever is shown, so browsing never interrupts the decoder pipeline.
 *
 * Over the picture, from the least to the most: nothing at all while a channel plays; the logo,
 * the clock and the channel's banner for a few seconds after a change; the channel panel, search
 * or a channel's dialog while browsing; a dimmed picture with a panel when a channel cannot
 * open. Settings, the sources, sign-in and the connection screen each take the whole screen.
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
    watch: WatchSide? = null,
    debugOverlay: @Composable (Modifier) -> Unit = {},
) {
    val playerFocus = remember { FocusRequester() }
    val consumedPresses = remember { mutableSetOf<Key>() }
    // Watch Party is made for the remote; a phone has it in the browser.
    val party = watch?.takeIf { !layout.touch && it.state.available }
    val watchPage = party?.state?.page?.takeIf { state.overlay == Overlay.NONE }
    val inRoom = party?.state?.inRoom == true
    val noticesShown = state.overlay == Overlay.NONE || state.overlay == Overlay.CHANNEL_LIST
    val playerCanFocus = state.overlay == Overlay.NONE && state.playbackError == null && watchPage == null
    val failure = state.playback.status as? PlaybackStatus.Failed
    // Upright, the list opens below the video, which stays in view with its indicators.
    val videoInView = state.overlay == Overlay.NONE || (layout.compact && state.overlay == Overlay.CHANNEL_LIST)
    val margins = Modifier.padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical)
    // A floating panel's edge sits outside the safe margin; a phone has only its own margin.
    val floating = if (layout.touch) {
        margins
    } else {
        Modifier.padding(horizontal = ZumrosDimens.FloatingInsetHorizontal, vertical = ZumrosDimens.FloatingInsetVertical)
    }
    val overlayNow = rememberUpdatedState(state.overlay)
    val tuned = state.tuned
    val bannerShown = state.showBanner && watchPage == null
    val topBar = tuned != null && topBarShown(
        compact = layout.compact,
        bannerShown = bannerShown,
        always = state.viewer.clockAlways,
        pictureClear = state.overlay == Overlay.NONE && failure == null && watchPage == null,
    )
    val belowClock = if (topBar) Modifier.padding(top = ZumrosDimens.ClockClearance) else Modifier
    // Which of its backup streams the channel plays from, once recovery has moved off its own address.
    val backup = if (tuned != null && tuned.key == state.playingKey && state.playback.address > 1) {
        (state.playback.address - 1) to (state.playback.addresses - 1)
    } else {
        null
    }

    KeepScreenOnWhilePlaying(state.playback.status)

    val watchEntry = party?.let { side ->
        remember(side, actions) {
            WatchEntry(waiting = side.state.waiting, inRoom = side.state.inRoom) {
                actions.onCloseChannelList()
                side.actions.onOpenWatch()
            }
        }
    }

    // In a room everything over the picture wears Watch Party's colours; the app's own screens never do.
    ZumrosTheme(if (inRoom) WatchPalette else RosePalette) {
        CompositionLocalProvider(LocalScreenLayout provides layout) {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .then(if (layout.touch) Modifier.windowInsetsPadding(PhoneBars) else Modifier)
                    .onPreviewKeyEvent { event -> handleRemoteKey(event, state, actions, consumedPresses, party) },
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
                        // The upright phone's video box is small already; it always shows the whole picture.
                        mode = if (layout.compact) AspectMode.FIT else state.viewer.aspectMode,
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
                            // A page of Watch Party keeps the keys; the error's own buttons wait under it.
                            failure != null && watchPage != null -> Text(
                                text = stringResource(R.string.playback_error_title),
                                style = ZumrosType.Title,
                                color = ZumrosColors.TextSecondary,
                                modifier = Modifier.align(Alignment.Center),
                            )

                            failure != null -> if (!layout.compact) {
                                // The picture steps back and the panel says what happened.
                                Box(Modifier.fillMaxSize().background(ZumrosColors.Dim).testTag(TAG_ERROR_DIM))
                                PlaybackErrorPanel(
                                    error = failure.error,
                                    triedAddresses = failure.triedAddresses,
                                    channel = tuned,
                                    onRetry = actions::onRetry,
                                    onChannelList = actions::onOpenChannelList,
                                    modifier = Modifier.align(Alignment.Center).then(margins),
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
                                Overlay.NONE -> BelowVideo(
                                    state,
                                    failure,
                                    backup,
                                    actions,
                                    PaddingValues(horizontal = layout.marginHorizontal, vertical = layout.marginVertical),
                                )
                                Overlay.CHANNEL_LIST -> ChannelBrowser(
                                    guide = state.guide,
                                    playingKey = state.playingKey,
                                    notice = state.notice,
                                    actions = actions,
                                )

                                Overlay.SIGN_IN, Overlay.SOURCES, Overlay.SETTINGS -> Unit
                            }
                        }
                    }
                } else {
                    if (topBar) PlayerTopBar(Modifier.align(Alignment.TopCenter), inRoom = inRoom)
                    if (bannerShown && tuned != null) {
                        InfoBanner(
                            channel = tuned,
                            loading = state.playback.status == PlaybackStatus.Preparing,
                            testMode = state.testMode,
                            backup = backup,
                            room = party?.let { bannerRoom(it.state) },
                            modifier = Modifier.align(Alignment.BottomCenter).then(floating),
                        )
                    }
                    if (state.overlay == Overlay.CHANNEL_LIST) {
                        ChannelBrowser(
                            guide = state.guide,
                            playingKey = state.playingKey,
                            notice = state.notice,
                            actions = actions,
                            watch = watchEntry,
                        )
                    }
                    if (party != null) {
                        WatchLayer(
                            side = party,
                            page = watchPage,
                            noticesShown = noticesShown,
                        )
                    }
                }

                ZumrosTheme(RosePalette) {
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

                        state.overlay == Overlay.SETTINGS -> SettingsScreen(state = state, actions = actions)
                    }
                }

                state.welcome?.let { name ->
                    WelcomeNotice(name, Modifier.align(Alignment.TopCenter).then(margins))
                }

                // Over the picture only: a form or a list under it could not be read.
                val pictureShown = state.overlay == Overlay.NONE || state.overlay == Overlay.CHANNEL_LIST
                if (pictureShown) debugOverlay(Modifier.align(Alignment.TopEnd).then(margins).then(belowClock))
            }
        }
    }

    LaunchedEffect(state.overlay) {
        watch?.actions?.onNoticesShown(noticesShown)
        if (state.overlay != Overlay.NONE) party?.actions?.onCovered()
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

/** The banner's room part: the room and how many are in it, then what is new or how this device stands to it. */
@Composable
private fun bannerRoom(watch: WatchUiState): Pair<String, String>? {
    val room = watch.room?.takeIf { watch.inRoom } ?: return null
    val people = stringResource(R.string.watch_people, room.members.count { it.online })
    val line = if (watch.unread > 0) {
        pluralStringResource(R.plurals.watch_banner_unread, watch.unread, watch.unread)
    } else {
        stringResource(R.string.watch_banner_place, placeText(watch.place))
    }
    return stringResource(R.string.watch_banner_room, room.name, people) to line
}

/** Greets the account by name for a few seconds; it never takes focus, so keys keep working. */
@Composable
private fun WelcomeNotice(name: String, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.welcome, name),
        style = ZumrosType.Heading,
        color = ZumrosColors.TextPrimary,
        modifier = modifier
            .testTag(TAG_WELCOME)
            .background(ZumrosColors.Panel, ZumrosShapes.Panel)
            .padding(horizontal = ZumrosDimens.SpaceL, vertical = ZumrosDimens.SpaceSm),
    )
}

/** Upright on a phone, below the video: the channel and how to reach the others, or what went wrong. */
@Composable
private fun BelowVideo(
    state: TvUiState,
    failure: PlaybackStatus.Failed?,
    backup: Pair<Int, Int>?,
    actions: TvActions,
    margins: PaddingValues,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ZumrosColors.Background)
            .verticalScroll(rememberScrollState())
            .padding(margins),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
    ) {
        val tuned = state.tuned
        when {
            // Its own Channel list button opens the list, so the one below is not repeated.
            failure != null -> PlaybackErrorPanel(
                error = failure.error,
                triedAddresses = failure.triedAddresses,
                channel = tuned,
                onRetry = actions::onRetry,
                onChannelList = actions::onOpenChannelList,
            )

            tuned != null -> {
                InfoBanner(
                    channel = tuned,
                    loading = state.playback.status == PlaybackStatus.Preparing,
                    testMode = state.testMode,
                    backup = backup,
                )
                Text(
                    text = stringResource(R.string.banner_hint_touch),
                    style = ZumrosType.Body,
                    color = ZumrosColors.TextSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (failure == null) {
            ZumrosButton(
                text = stringResource(R.string.banner_channels),
                onClick = actions::onOpenChannelList,
                primary = tuned == null,
                modifier = Modifier.testTag(TAG_OPEN_CHANNELS),
            )
        }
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
                    Overlay.SIGN_IN, Overlay.SOURCES, Overlay.SETTINGS -> Unit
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
    party: WatchSide?,
): Boolean {
    val down = event.type == KeyEventType.KeyDown
    if (event.type == KeyEventType.KeyUp && consumedPresses.remove(event.key)) return true
    if (down && event.nativeKeyEvent.repeatCount == 0) consumedPresses -= event.key
    val handled = handleVideoKey(event, state, actions, party)
    if (handled && down) consumedPresses += event.key
    return handled || (down && event.key in consumedPresses)
}

/** Held keys repeat KEY_DOWN; the banner follows each one while loading waits for presses to settle. */
private fun handleVideoKey(event: KeyEvent, state: TvUiState, actions: TvActions, party: WatchSide?): Boolean {
    if (state.overlay != Overlay.NONE || party?.state?.page != null) return false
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
            // Right opens the room this device is in, or, once the banner is there, Watch Party.
            val opensWatch = event.key == Key.DirectionRight && party != null && (party.state.inRoom || state.showBanner)
            if (down) {
                if (!opensWatch) actions.onShowInfo() else if (event.nativeKeyEvent.repeatCount == 0) party.actions.onOpenWatch()
            }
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
const val TAG_ERROR_DIM = "error-dim"
const val TAG_WELCOME = "welcome"
const val WELCOME_VISIBLE_MS = 4_000L
const val TAG_OPEN_CHANNELS = "open-channels"
