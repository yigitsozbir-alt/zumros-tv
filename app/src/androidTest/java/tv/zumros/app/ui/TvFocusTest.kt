package tv.zumros.app.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.channels.StreamBackup
import tv.zumros.app.core.playback.PlaybackError
import tv.zumros.app.core.playback.PlaybackState
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.Playlist
import tv.zumros.app.ui.channels.ChannelListOverlay
import tv.zumros.app.ui.channels.channelTag
import tv.zumros.app.ui.player.TAG_NEXT_CHANNEL
import tv.zumros.app.ui.player.TAG_RECOVERING
import tv.zumros.app.ui.player.TAG_RETRY
import tv.zumros.app.ui.player.TAG_TRIED_STREAMS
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

    private fun playingState(status: PlaybackStatus = PlaybackStatus.Playing) = TvUiState(
        startupComplete = true,
        channels = channels,
        tuned = TunedChannel("id:ch1", 1, "Channel 1", "Group"),
        playingKey = "id:ch1",
        playback = PlaybackState(status = status),
    )

    private fun showChannelList(playingKey: String, actions: TvActions) {
        val lineup = Lineup.build(Playlist(channels, epgUrls = emptyList(), skippedEntries = 0, truncated = false))
        val guide = ChannelGuide(lineup = lineup, categories = lineup.categories(), rows = lineup.view(Category.All))
        composeRule.setContent {
            ZumrosTheme {
                ChannelListOverlay(guide, playingKey, notice = null, canRefresh = false, refreshing = false, actions = actions)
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
    fun okOnVideoOpensTheChannelList() {
        val actions = RecordingActions()
        showTvScreen(playingState(), actions)

        composeRule.onNodeWithTag(TAG_PLAYER).performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        assertEquals(1, actions.channelListOpened)
    }

    @Test
    fun playbackErrorFocusesRetryAndRightReachesNextChannel() {
        val actions = RecordingActions()
        showTvScreen(playingState(PlaybackStatus.Failed(PlaybackError.CHANNEL_UNAVAILABLE)), actions)

        composeRule.onNodeWithTag(TAG_RETRY).assertIsFocused()
        composeRule.onNodeWithTag(TAG_RETRY).performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_NEXT_CHANNEL).assertIsFocused()

        composeRule.onNodeWithTag(TAG_NEXT_CHANNEL).performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(1, actions.nextChannel)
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
    fun aFailedRecoveryOffersRetry() {
        val actions = RecordingActions()
        showTvScreen(playingState(PlaybackStatus.Failed(PlaybackError.NO_CONNECTION, triedAddresses = 3)), actions)

        composeRule.onNodeWithTag(TAG_TRIED_STREAMS).assertExists()
        composeRule.onNodeWithTag(TAG_RETRY).assertIsFocused()
        composeRule.onNodeWithTag(TAG_RETRY).performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        assertEquals(1, actions.retried)
    }

    private class RecordingActions : TvActions {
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

        override fun onShowInfo() = Unit
        override fun onOpenChannelList() {
            channelListOpened++
        }

        override fun onOpenImport() = Unit
        override fun onBack() = Unit
        override fun onImportUrlChanged(url: String) = Unit
        override fun onImportSubmit() = Unit
        override fun onUseTestChannels() = Unit
        override fun onCategorySelected(category: Category) = Unit
        override fun onOpenSearch() = Unit
        override fun onSearchQueryChanged(query: String) = Unit
        override fun onChannelOptions(key: String) = Unit
        override fun onToggleFavorite(key: String) = Unit
        override fun onToggleHidden(key: String) = Unit
        override fun onStartMove(key: String) = Unit
        override fun onMoveChannel(delta: Int) = Unit
        override fun onStartNumbering(key: String) = Unit
        override fun onNumberTextChanged(text: String) = Unit
        override fun onNumberSubmit() = Unit
        override fun onResetNumberingRequested(key: String) = Unit
        override fun onResetNumberingConfirmed() = Unit
        override fun onCloseEditor() = Unit
        override fun onRefreshPlaylist() = Unit
        override fun onSourceFormSelected(form: SourceForm) = Unit
        override fun onXtreamServerChanged(text: String) = Unit
        override fun onXtreamUsernameChanged(text: String) = Unit
        override fun onXtreamPasswordChanged(text: String) = Unit
        override fun onXtreamSubmit() = Unit
        override fun onOpenBackups(key: String) = Unit
        override fun onLinkBackup(key: String, backupKey: String) = Unit
        override fun onRemoveBackup(key: String, backup: StreamBackup) = Unit
        override fun onStartBackupAddress(key: String) = Unit
        override fun onBackupAddressChanged(text: String) = Unit
        override fun onBackupAddressSubmit() = Unit
    }
}
