package tv.zumros.app.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.playback.PlaybackError
import tv.zumros.app.core.playback.PlaybackState
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.data.settings.ViewerPrefs
import tv.zumros.app.ui.brand.TAG_BRAND_MARK
import tv.zumros.app.ui.channels.TAG_CHANNEL_LIST
import tv.zumros.app.ui.channels.channelTag
import tv.zumros.app.ui.components.TAG_CLOCK
import tv.zumros.app.ui.player.TAG_BANNER
import tv.zumros.app.ui.player.TAG_BANNER_GROUP
import tv.zumros.app.ui.player.TAG_BANNER_LOADING
import tv.zumros.app.ui.player.TAG_BUFFERING
import tv.zumros.app.ui.player.TAG_ERROR_CHANNEL
import tv.zumros.app.ui.player.TAG_ERROR_CHANNEL_LIST
import tv.zumros.app.ui.player.TAG_ERROR_PANEL
import tv.zumros.app.ui.player.TAG_RECOVERING
import tv.zumros.app.ui.player.TAG_RETRY
import tv.zumros.app.ui.player.TAG_TOP_BAR
import tv.zumros.app.ui.player.TAG_TRIED_STREAMS
import tv.zumros.app.ui.player.TAG_UNSTABLE
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosTheme

/**
 * The playing picture and what comes over it, driven with key events as a remote would; no
 * clicks or touches. The channel panel's own behaviour is in `ChannelPanelFocusTest`.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class TvFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val channels = testChannels(40)

    private fun playingState(status: PlaybackStatus = PlaybackStatus.Playing, playing: Int = 1) = TvUiState(
        startupComplete = true,
        channels = channels,
        tuned = TunedChannel("id:ch$playing", playing, "Channel $playing", "Group"),
        playingKey = "id:ch$playing",
        playback = PlaybackState(status = status),
        guide = guideOf(lineupOf(channels)),
    )

    private fun showTvScreen(state: TvUiState, actions: TvActions) {
        composeRule.setContent {
            ZumrosTheme { TvScreen(state = state, actions = actions, onAttachSurface = {}, onDetachSurface = {}) }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun upAndDownOnVideoChangeChannel() {
        val actions = RecordingActions()
        showTvScreen(playingState(), actions)

        composeRule.onNodeWithTag(TAG_PLAYER).assertIsFocused()
        composeRule.onNodeWithTag(TAG_PLAYER).performKeyInput {
            pressKey(Key.DirectionUp)
            pressKey(Key.ChannelDown)
        }
        composeRule.waitForIdle()

        assertEquals(listOf(+1, -1), actions.steps)
    }

    @Test
    fun heldUpOnVideoChangesChannelOnEveryRepeat() {
        val actions = RecordingActions()
        showTvScreen(playingState(), actions)

        val player = composeRule.onNodeWithTag(TAG_PLAYER)
        player.performKeyPress(remoteKey(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_UP))
        player.performKeyPress(remoteKey(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_UP, repeat = 1))
        player.performKeyPress(remoteKey(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_UP, repeat = 2))
        player.performKeyPress(remoteKey(AndroidKeyEvent.ACTION_UP, AndroidKeyEvent.KEYCODE_DPAD_UP))
        composeRule.waitForIdle()

        assertEquals(listOf(+1, +1, +1), actions.steps)
    }

    @Test
    fun leftAndRightOnVideoAskForTheBanner() {
        val actions = RecordingActions()
        showTvScreen(playingState(), actions)

        composeRule.onNodeWithTag(TAG_PLAYER).performKeyInput {
            pressKey(Key.DirectionLeft)
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()

        assertEquals(2, actions.infoShown)
        assertEquals(emptyList<Int>(), actions.steps)
    }

    @Test
    fun okOnVideoOpensTheChannelList() {
        val actions = RecordingActions()
        showTvScreen(playingState(), actions)

        composeRule.onNodeWithTag(TAG_PLAYER).performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        assertEquals(1, actions.channelListOpened)
    }

    /**
     * A remote holds OK down long enough for the list to open and take focus before the
     * release arrives. That release belongs to the press that opened the list and must not
     * click whatever has focus there.
     */
    @Test
    fun okReleaseAfterTheChannelListOpensActivatesNothing() {
        val screen = ScreenHarness(playingState(playing = 25))
        showTvScreen(screen)

        composeRule.onNodeWithTag(TAG_PLAYER).performKeyPress(okEvent(AndroidKeyEvent.ACTION_DOWN))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(channelTag("id:ch25")).assertIsFocused()

        composeRule.onNodeWithTag(channelTag("id:ch25")).performKeyPress(okEvent(AndroidKeyEvent.ACTION_UP))
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), screen.selected)
        assertEquals(0, screen.settingsOpened)
        assertEquals(Overlay.CHANNEL_LIST, screen.state.overlay)
        composeRule.onNodeWithTag(channelTag("id:ch25")).assertIsFocused()
    }

    @Test
    fun heldOkThatOpenedTheChannelListActivatesNothing() {
        val screen = ScreenHarness(playingState(playing = 25))
        showTvScreen(screen)

        composeRule.onNodeWithTag(TAG_PLAYER).performKeyPress(okEvent(AndroidKeyEvent.ACTION_DOWN))
        composeRule.waitForIdle()
        val row = composeRule.onNodeWithTag(channelTag("id:ch25"))
        row.performKeyPress(okEvent(AndroidKeyEvent.ACTION_DOWN, repeat = 1))
        row.performKeyPress(okEvent(AndroidKeyEvent.ACTION_DOWN, repeat = 2))
        row.performKeyPress(okEvent(AndroidKeyEvent.ACTION_UP))
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), screen.selected)
        assertEquals(emptyList<String>(), screen.optionsOpened)
        assertEquals(0, screen.settingsOpened)
        assertEquals(Overlay.CHANNEL_LIST, screen.state.overlay)
    }

    @Test
    fun aNewOkPressInTheOpenedListSelectsTheFocusedChannel() {
        val screen = ScreenHarness(playingState(playing = 25))
        showTvScreen(screen)

        composeRule.onNodeWithTag(TAG_PLAYER).performKeyPress(okEvent(AndroidKeyEvent.ACTION_DOWN))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(channelTag("id:ch25")).performKeyPress(okEvent(AndroidKeyEvent.ACTION_UP))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(channelTag("id:ch25")).performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(channelTag("id:ch26")).assertIsFocused()

        composeRule.onNodeWithTag(channelTag("id:ch26")).performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        assertEquals(listOf("id:ch26"), screen.selected)
        assertEquals(Overlay.NONE, screen.state.overlay)
    }

    @Test
    fun theChannelPanelFloatsAtTheLeftAndHasThePictureToItself() {
        // Even a viewer who keeps the logo and the clock on screen does not see them beside the panel.
        val state = playingState(playing = 25).copy(overlay = Overlay.CHANNEL_LIST, viewer = ViewerPrefs(clockAlways = true))
        showTvScreen(state, RecordingActions())

        val screen = composeRule.onRoot().getBoundsInRoot()
        val panel = composeRule.onNodeWithTag(TAG_CHANNEL_LIST).assertIsDisplayed().getBoundsInRoot()
        assertTrue("panel $panel floats inside $screen", panel.left > screen.left && panel.top > screen.top && panel.bottom < screen.bottom)
        assertTrue("panel ${panel.width} of ${screen.width}", panel.right <= screen.width * MAX_PANEL_REACH)
        composeRule.onNodeWithTag(channelTag("id:ch25")).assertIsFocused()
        composeRule.onNodeWithTag(TAG_TOP_BAR).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_CLOCK).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_BANNER).assertDoesNotExist()
    }

    @Test
    fun playbackErrorFocusesRetryAndRightReachesTheChannelListAndNothingElse() {
        val actions = RecordingActions()
        showTvScreen(playingState(PlaybackStatus.Failed(PlaybackError.CHANNEL_UNAVAILABLE)), actions)

        composeRule.onNodeWithTag(TAG_RETRY).assertIsFocused()
        composeRule.onNodeWithTag(TAG_RETRY).performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_ERROR_CHANNEL_LIST).assertIsFocused()

        // No other channel is offered: there is nothing further to the right.
        composeRule.onNodeWithTag(TAG_ERROR_CHANNEL_LIST).performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_ERROR_CHANNEL_LIST).assertIsFocused()
        composeRule.onNodeWithTag(TAG_ERROR_CHANNEL_LIST).performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        assertEquals(1, actions.channelListOpened)
        assertEquals(emptyList<Int>(), actions.steps)
    }

    @Test
    fun aPlaybackErrorDimsThePictureNamesTheChannelAndShowsNoBannerOrClock() {
        val state = playingState(PlaybackStatus.Failed(PlaybackError.CHANNEL_UNAVAILABLE), playing = 7)
        showTvScreen(state.copy(bannerVisible = true, viewer = ViewerPrefs(clockAlways = true)), RecordingActions())

        composeRule.onNodeWithTag(TAG_ERROR_DIM).assertExists()
        composeRule.onNodeWithTag(TAG_ERROR_PANEL).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_ERROR_CHANNEL).assertTextEquals("7 · Channel 7")
        composeRule.onNodeWithTag(TAG_BANNER).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_TOP_BAR).assertDoesNotExist()
    }

    @Test
    fun upAndDownStillChangeChannelBehindAPlaybackError() {
        val actions = RecordingActions()
        showTvScreen(playingState(PlaybackStatus.Failed(PlaybackError.CHANNEL_UNAVAILABLE)), actions)

        composeRule.onNodeWithTag(TAG_RETRY).performKeyInput {
            pressKey(Key.DirectionUp)
            pressKey(Key.DirectionDown)
        }
        composeRule.waitForIdle()

        assertEquals(listOf(+1, -1), actions.steps)
        composeRule.onNodeWithTag(TAG_RETRY).assertIsFocused()
    }

    @Test
    fun theBannerShowsTheLogoAndTheClockWithoutTakingFocusFromTheVideo() {
        showTvScreen(playingState().copy(bannerVisible = true), RecordingActions())

        composeRule.onNodeWithTag(TAG_BANNER).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_BANNER_GROUP, useUnmergedTree = true).assertTextEquals("Group")
        composeRule.onNodeWithTag(TAG_CLOCK).assertIsDisplayed()
        composeRule.onNode(hasTestTag(TAG_BRAND_MARK) and hasAnyAncestor(hasTestTag(TAG_TOP_BAR))).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_PLAYER).assertIsFocused()
    }

    @Test
    fun withoutTheBannerNothingIsOverThePicture() {
        showTvScreen(playingState().copy(bannerVisible = false), RecordingActions())

        composeRule.onNodeWithTag(TAG_BANNER).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_CLOCK).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_BRAND_MARK).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_PLAYER).assertIsFocused()
    }

    @Test
    fun aViewerWhoChoseSoKeepsTheLogoAndTheClockOverThePictureWithoutTheBanner() {
        showTvScreen(playingState().copy(bannerVisible = false, viewer = ViewerPrefs(clockAlways = true)), RecordingActions())

        composeRule.onNodeWithTag(TAG_BANNER).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_CLOCK).assertIsDisplayed()
        composeRule.onNode(hasTestTag(TAG_BRAND_MARK) and hasAnyAncestor(hasTestTag(TAG_TOP_BAR))).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_PLAYER).assertIsFocused()
    }

    @Test
    fun whileAChannelOpensTheBannerSaysSoWithoutAKeyPress() {
        showTvScreen(playingState(PlaybackStatus.Preparing).copy(bannerVisible = false), RecordingActions())

        composeRule.onNodeWithTag(TAG_BANNER).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_BANNER_LOADING, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag(TAG_PLAYER).assertIsFocused()
    }

    @Test
    fun aStallShowsItsCardOnlyAfterAShortDelay() {
        composeRule.mainClock.autoAdvance = false
        showTvScreen(playingState(PlaybackStatus.Buffering), RecordingActions())
        composeRule.mainClock.advanceTimeBy(ZumrosMotion.BUFFERING_INDICATOR_DELAY_MS / 2)

        composeRule.onNodeWithTag(TAG_BUFFERING).assertDoesNotExist()

        composeRule.mainClock.advanceTimeBy(ZumrosMotion.BUFFERING_INDICATOR_DELAY_MS)

        composeRule.onNodeWithTag(TAG_BUFFERING).assertExists()
        composeRule.onNodeWithTag(TAG_PLAYER).assertIsFocused()
    }

    @Test
    fun recoveryShowsWhichBackupIsTriedAndKeepsKeysOnTheVideo() {
        val actions = RecordingActions()
        val state = playingState(PlaybackStatus.Buffering)
        showTvScreen(state.copy(playback = state.playback.copy(recovering = true, address = 2, addresses = 3)), actions)

        composeRule.onNodeWithTag(TAG_RECOVERING).assertExists()
        composeRule.onNodeWithTag(TAG_PLAYER).assertIsFocused()
    }

    @Test
    fun anUnstableConnectionWarnsWithoutTakingFocusFromTheVideo() {
        val actions = RecordingActions()
        val state = playingState(PlaybackStatus.Playing)
        showTvScreen(state.copy(playback = state.playback.copy(unstable = true)), actions)

        composeRule.onNodeWithTag(TAG_UNSTABLE).assertExists()
        composeRule.onNodeWithTag(TAG_PLAYER).assertIsFocused()
    }

    @Test
    fun theWelcomeNamesTheAccountLeavesKeysOnTheVideoAndGoesAwayByItself() {
        composeRule.mainClock.autoAdvance = false
        val screen = ScreenHarness(playingState().copy(welcome = "Zümra"))
        showTvScreen(screen)
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag(TAG_WELCOME).assertIsDisplayed().assertTextContains("Zümra", substring = true)
        composeRule.onNodeWithTag(TAG_PLAYER).assertIsFocused()

        composeRule.mainClock.advanceTimeBy(WELCOME_VISIBLE_MS)
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag(TAG_WELCOME).assertDoesNotExist()
        assertEquals(1, screen.welcomesShown)
    }

    @Test
    fun aFailedRecoveryOffersRetry() {
        val actions = RecordingActions()
        showTvScreen(playingState(PlaybackStatus.Failed(PlaybackError.NO_CONNECTION, triedAddresses = 3)), actions)

        composeRule.onNodeWithTag(TAG_TRIED_STREAMS).assertExists()
        composeRule.onNodeWithTag(TAG_RETRY).assertIsFocused()
        composeRule.onNodeWithTag(TAG_RETRY).performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        assertEquals(1, actions.retried)
    }

    private fun showTvScreen(screen: ScreenHarness) {
        composeRule.setContent {
            ZumrosTheme { TvScreen(state = screen.state, actions = screen, onAttachSurface = {}, onDetachSurface = {}) }
        }
        composeRule.waitForIdle()
    }

    /** Opens and closes overlays the way `MainViewModel` does, so the screen recomposes between key events. */
    /** Debug builds draw their metrics over the picture; a form or a list under them could not be read. */
    @Test
    fun whatDebugBuildsDrawStaysOverThePictureAndOffEveryFullScreen() {
        var screen by mutableStateOf(playingState())
        composeRule.setContent {
            ZumrosTheme {
                TvScreen(
                    state = screen,
                    actions = RecordingActions(),
                    onAttachSurface = {},
                    onDetachSurface = {},
                    debugOverlay = { modifier -> Box(modifier.size(DEBUG_MARK).testTag(TAG_DEBUG_MARK)) },
                )
            }
        }
        composeRule.onNodeWithTag(TAG_DEBUG_MARK).assertIsDisplayed()

        screen = playingState().copy(overlay = Overlay.CHANNEL_LIST)
        composeRule.onNodeWithTag(TAG_DEBUG_MARK).assertIsDisplayed()

        val fullScreens = listOf(
            playingState().copy(overlay = Overlay.SETTINGS),
            playingState().copy(overlay = Overlay.SOURCES),
            TvUiState(startupComplete = true, overlay = Overlay.SIGN_IN),
            TvUiState(startupComplete = true, overlay = Overlay.SIGN_IN, online = false),
        )
        for (fullScreen in fullScreens) {
            screen = fullScreen
            composeRule.waitForIdle()
            assertEquals(
                "over ${fullScreen.overlay}, online ${fullScreen.online}",
                0,
                composeRule.onAllNodes(hasTestTag(TAG_DEBUG_MARK)).fetchSemanticsNodes().size,
            )
        }
    }

    private class ScreenHarness(initial: TvUiState) : TvActions by RecordingActions() {
        var state by mutableStateOf(initial)
        val selected = mutableListOf<String>()
        val optionsOpened = mutableListOf<String>()
        var settingsOpened = 0
        var welcomesShown = 0

        override fun onWelcomeShown() {
            welcomesShown++
            state = state.copy(welcome = null)
        }

        override fun onOpenChannelList() {
            state = state.copy(overlay = Overlay.CHANNEL_LIST)
        }

        override fun onChannelSelected(key: String) {
            selected += key
            state = state.copy(overlay = Overlay.NONE, playingKey = key)
        }

        override fun onOpenSettings() {
            settingsOpened++
            state = state.copy(overlay = Overlay.SETTINGS)
        }

        override fun onChannelOptions(key: String) {
            optionsOpened += key
        }

        override fun onBack() {
            state = state.copy(overlay = Overlay.NONE)
        }
    }

    private class RecordingActions : NoOpActions() {
        val steps = mutableListOf<Int>()
        var channelListOpened = 0
        var infoShown = 0
        var retried = 0

        override fun onChannelStep(delta: Int) {
            steps += delta
        }

        override fun onShowInfo() {
            infoShown++
        }

        override fun onRetry() {
            retried++
        }

        override fun onOpenChannelList() {
            channelListOpened++
        }
    }
}

/** The floating panel ends well inside the left half of the screen; the rest stays picture. */
private const val MAX_PANEL_REACH = 0.4f

private const val TAG_DEBUG_MARK = "debug-mark"
private val DEBUG_MARK = 10.dp
