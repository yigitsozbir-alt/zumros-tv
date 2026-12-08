package tv.zumros.app

import androidx.lifecycle.ViewModelProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.playback.PlaybackError
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.ui.MainViewModel

/**
 * End-to-end smoke test of the real Media3 player with the debug-only synthetic test
 * channels. On an emulator this proves the pipeline works; it says nothing about
 * performance or about real streams on the target device.
 */
@RunWith(AndroidJUnit4::class)
class TestChannelsPlaybackTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val viewModel: MainViewModel
        get() = ViewModelProvider(composeRule.activity)[MainViewModel::class.java]

    private fun waitForStatus(key: String, timeoutMs: Long = PLAYBACK_TIMEOUT_MS, matches: (PlaybackStatus) -> Boolean) {
        composeRule.waitUntil(timeoutMs) {
            val state = viewModel.uiState.value
            state.playingKey == key && matches(state.playback.status)
        }
    }

    @Test
    fun testChannelsPlayAndErrorChannelsFailClearly() {
        composeRule.runOnUiThread { viewModel.onUseTestChannels() }
        composeRule.waitUntil(PLAYBACK_TIMEOUT_MS) { viewModel.uiState.value.channels.size == TEST_CHANNEL_COUNT }

        composeRule.runOnUiThread { viewModel.onChannelSelected(HLS_1080) }
        waitForStatus(HLS_1080) { it == PlaybackStatus.Playing }
        assertNotNull(viewModel.uiState.value.playback.videoAspectRatio)

        composeRule.runOnUiThread { viewModel.onChannelSelected(TS_720) }
        waitForStatus(TS_720) { it == PlaybackStatus.Playing }

        composeRule.runOnUiThread { viewModel.onChannelSelected(MISSING) }
        waitForStatus(MISSING) { it is PlaybackStatus.Failed }
        assertEquals(PlaybackStatus.Failed(PlaybackError.CHANNEL_UNAVAILABLE), viewModel.uiState.value.playback.status)

        composeRule.runOnUiThread { viewModel.onChannelSelected(DASH) }
        waitForStatus(DASH) { it is PlaybackStatus.Failed }
        assertEquals(PlaybackStatus.Failed(PlaybackError.UNSUPPORTED_STREAM), viewModel.uiState.value.playback.status)

        composeRule.runOnUiThread { viewModel.onChannelSelected(DRM) }
        waitForStatus(DRM) { it is PlaybackStatus.Failed }
        assertEquals(PlaybackStatus.Failed(PlaybackError.PROTECTED_STREAM), viewModel.uiState.value.playback.status)

        // A failed channel does not stop the next one from playing on the same player.
        composeRule.runOnUiThread { viewModel.onChannelSelected(HLS_1080) }
        waitForStatus(HLS_1080) { it == PlaybackStatus.Playing }
    }

    private companion object {
        const val PLAYBACK_TIMEOUT_MS = 60_000L
        const val TEST_CHANNEL_COUNT = 5
        const val HLS_1080 = "id:test-hls-1080"
        const val TS_720 = "id:test-ts-720"
        const val MISSING = "id:test-missing"
        const val DASH = "id:test-dash"
        const val DRM = "id:test-drm"
    }
}
