package tv.zumros.app.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.playback.PlaybackError
import tv.zumros.app.core.playback.PlaybackState
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.Playlist
import tv.zumros.app.ui.brand.TAG_BRAND_MARK
import tv.zumros.app.ui.channels.ChannelListOverlay
import tv.zumros.app.ui.channels.TAG_CHANNEL_LIST
import tv.zumros.app.ui.channels.channelTag
import tv.zumros.app.ui.components.TAG_CLOCK
import tv.zumros.app.ui.player.TAG_BANNER
import tv.zumros.app.ui.player.TAG_ERROR_CHANNEL_LIST
import tv.zumros.app.ui.player.TAG_NEXT_CHANNEL
import tv.zumros.app.ui.player.TAG_RECOVERING
import tv.zumros.app.ui.player.TAG_RETRY
import tv.zumros.app.ui.player.TAG_TRIED_STREAMS
import tv.zumros.app.ui.player.TAG_UNSTABLE
import tv.zumros.app.ui.theme.ZumrosTheme

/** D-pad behaviour, driven with key events as a remote would; no clicks or touches. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class TvFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val channels = (1..40).map { n ->
        Channel(
            key = "id:ch$n",
            number = n,
            name = "Channel $n",
            group = "Group",
            logoUrl = null,
            streamUrl = "https://live.example.com/$n.m3u8",
            tvgId = "ch$n",
            tvgName = null,
            userAgent = null,
            referrer = null,
            drmProtected = false,
        )
    }

    private fun playingState(status: PlaybackStatus = PlaybackStatus.Playing, playing: Int = 1) = TvUiState(
        startupComplete = true,
        channels = channels,
        tuned = TunedChannel("id:ch$playing", playing, "Channel $playing", "Group"),
        playingKey = "id:ch$playing",
        playback = PlaybackState(status = status),
        guide = channelGuide(),
    )

    private fun channelGuide(): ChannelGuide {
        val lineup = Lineup.build(Playlist(channels, epgUrls = emptyList(), skippedEntries = 0, truncated = false))
        return ChannelGuide(lineup = lineup, categories = lineup.categories(), rows = lineup.view(Category.All))
    }

    private fun showChannelList(playingKey: String, actions: TvActions) {
        composeRule.setContent {
            ZumrosTheme {
                ChannelListOverlay(channelGuide(), playingKey, notice = null, canRefresh = false, refreshing = false, actions = actions)
            }
        }
        composeRule.waitForIdle()
    }

    private fun showTvScreen(state: TvUiState, actions: TvActions) {
        composeRule.setContent {
            ZumrosTheme { TvScreen(state = state, actions = actions, onAttachSurface = {}, onDetachSurface = {}) }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun channelListOpensFocusedOnThePlayingChannel() {
        showChannelList(playingKey = "id:ch25", RecordingActions())

        composeRule.onNodeWithTag(channelTag("id:ch25")).assertIsFocused()
    }

    @Test
    fun dpadDownInTheChannelListMovesToTheNextChannel() {
        showChannelList(playingKey = "id:ch25", RecordingActions())

        composeRule.onNodeWithTag(channelTag("id:ch25")).performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(channelTag("id:ch26")).assertIsFocused()
    }

    @Test
    fun okOnAChannelSelectsItByKey() {
        val actions = RecordingActions()
        showChannelList(playingKey = "id:ch3", actions)

        composeRule.onNodeWithTag(channelTag("id:ch3")).performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        assertEquals("id:ch3", actions.selected)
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
        assertEquals(0, screen.sourcesOpened)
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
        assertEquals(0, screen.sourcesOpened)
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
    fun playbackErrorFocusesRetryAndRightReachesTheChannelListThenNextChannel() {
        val actions = RecordingActions()
        showTvScreen(playingState(PlaybackStatus.Failed(PlaybackError.CHANNEL_UNAVAILABLE)), actions)

        composeRule.onNodeWithTag(TAG_RETRY).assertIsFocused()
        composeRule.onNodeWithTag(TAG_RETRY).performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_ERROR_CHANNEL_LIST).assertIsFocused()
        composeRule.onNodeWithTag(TAG_ERROR_CHANNEL_LIST).performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_NEXT_CHANNEL).assertIsFocused()

        composeRule.onNodeWithTag(TAG_NEXT_CHANNEL).performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(1, actions.nextChannel)
    }

    @Test
    fun theChannelListButtonOfAPlaybackErrorOpensTheList() {
        val actions = RecordingActions()
        showTvScreen(playingState(PlaybackStatus.Failed(PlaybackError.CHANNEL_UNAVAILABLE)), actions)

        composeRule.onNodeWithTag(TAG_RETRY).performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_ERROR_CHANNEL_LIST).performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        assertEquals(1, actions.channelListOpened)
        assertEquals(0, actions.nextChannel)
    }

    @Test
    fun theBannerShowsTheLogoAndTheClockWithoutTakingFocusFromTheVideo() {
        showTvScreen(playingState().copy(bannerVisible = true), RecordingActions())

        composeRule.onNodeWithTag(TAG_BANNER).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_CLOCK).assertIsDisplayed()
        composeRule.onNode(hasTestTag(TAG_BRAND_MARK) and hasAnyAncestor(hasTestTag(TAG_TOP_BAR))).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_PLAYER).assertIsFocused()
    }

    @Test
    fun withoutTheBannerTheVideoHasNoClockOrLogoOverIt() {
        showTvScreen(playingState().copy(bannerVisible = false), RecordingActions())

        composeRule.onNodeWithTag(TAG_CLOCK).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_BRAND_MARK).assertDoesNotExist()
    }

    @Test
    fun theChannelListShowsTheLogoAtItsTopAndTheClockBesideIt() {
        showTvScreen(playingState().copy(overlay = Overlay.CHANNEL_LIST), RecordingActions())

        composeRule.onNode(hasTestTag(TAG_BRAND_MARK) and hasAnyAncestor(hasTestTag(TAG_CHANNEL_LIST))).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_CLOCK).assertIsDisplayed()
        composeRule.onNodeWithTag(channelTag("id:ch1")).assertIsFocused()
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

    private fun okEvent(action: Int, repeat: Int = 0) = remoteKey(action, AndroidKeyEvent.KEYCODE_DPAD_CENTER, repeat)

    private fun remoteKey(action: Int, keyCode: Int, repeat: Int = 0) =
        KeyEvent(AndroidKeyEvent(0L, 0L, action, keyCode, repeat))

    private fun showTvScreen(screen: ScreenHarness) {
        composeRule.setContent {
            ZumrosTheme { TvScreen(state = screen.state, actions = screen, onAttachSurface = {}, onDetachSurface = {}) }
        }
        composeRule.waitForIdle()
    }

    /** Opens and closes overlays the way `MainViewModel` does, so the screen recomposes between key events. */
    private class ScreenHarness(initial: TvUiState) : TvActions by RecordingActions() {
        var state by mutableStateOf(initial)
        val selected = mutableListOf<String>()
        val optionsOpened = mutableListOf<String>()
        var sourcesOpened = 0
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

        override fun onOpenSources() {
            sourcesOpened++
            state = state.copy(overlay = Overlay.SOURCES)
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
        var nextChannel = 0
        var selected: String? = null
        var retried = 0

        override fun onChannelStep(delta: Int) {
            steps += delta
        }

        override fun onChannelSelected(key: String) {
            selected = key
        }

        override fun onNextChannel() {
            nextChannel++
        }

        override fun onRetry() {
            retried++
        }

        override fun onOpenChannelList() {
            channelListOpened++
        }
    }
}
