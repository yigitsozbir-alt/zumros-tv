package tv.zumros.app.playback

import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.net.HttpClients
import tv.zumros.app.core.playback.PlaybackEngineFactory
import tv.zumros.app.core.playback.PlaybackEvents
import tv.zumros.app.core.playback.PlaybackRequest
import tv.zumros.app.core.playback.PlaybackTuning
import tv.zumros.app.core.playback.PlayerController
import tv.zumros.app.core.playback.StreamType

/**
 * A speech service claims the speaker for as long as it listens. The real Media3 player pauses
 * for such a claim, and must not while the viewer says a message.
 */
@RunWith(AndroidJUnit4::class)
class QuietPlaybackTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val audio = context.getSystemService(AudioManager::class.java)
    private val claim = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        .setOnAudioFocusChangeListener {}
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: PlayerController

    @Volatile
    private var playing = false

    @After
    fun tearDown() {
        audio.abandonAudioFocusRequest(claim)
        if (::controller.isInitialized) instrumentation.runOnMainSync { controller.stop() }
        scope.cancel()
    }

    @Test
    fun theChannelPlaysOnWhileTheViewerSpeaksAndGivesWayAsEverAfterwards() {
        play()
        await("the channel") { playing }

        claimSpeaker()
        await("the pause for another app") { !playing }
        audio.abandonAudioFocusRequest(claim)
        await("the channel again") { playing }

        instrumentation.runOnMainSync { controller.quiet(true) }
        claimSpeaker()
        playsOn("the channel behind the message")
        // The service lets the speaker go when it likes, often after its last word.
        instrumentation.runOnMainSync { controller.quiet(false) }
        playsOn("the channel with its sound back")
        audio.abandonAudioFocusRequest(claim)
        playsOn("the channel alone")

        claimSpeaker()
        await("the pause for another app, after the message") { !playing }
    }

    private fun play() {
        val tuning = PlaybackTuning.forDevice(memoryClassMb = MEMORY_CLASS_MB, isLowRamDevice = false)
        val stream = HttpClients(OkHttpClient()).stream
        val factory = PlaybackEngineFactory { events, seed -> ExoPlaybackEngine(context, stream, tuning, seed, Watched(events)) }
        instrumentation.runOnMainSync {
            controller = PlayerController(factory, scope)
            controller.start()
            controller.play(PlaybackRequest(id = "id:quiet", url = CHANNEL, type = StreamType.infer(CHANNEL), loop = true))
        }
    }

    private inner class Watched(private val events: PlaybackEvents) : PlaybackEvents by events {
        override fun onPlayingChanged(playing: Boolean) {
            this@QuietPlaybackTest.playing = playing
            events.onPlayingChanged(playing)
        }
    }

    private fun claimSpeaker() = assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audio.requestAudioFocus(claim))

    /** After the time a pause takes to arrive: one for the speaker lasts until it is let go. */
    private fun playsOn(what: String) {
        Thread.sleep(SETTLED_MS)
        await(what) { playing }
    }

    private fun await(what: String, matches: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (!matches()) {
            check(SystemClock.uptimeMillis() < deadline) { "No sign of $what after $TIMEOUT_MS ms" }
            Thread.sleep(POLL_MS)
        }
    }

    private companion object {
        /** The debug build's synthetic channel, over and over. */
        const val CHANNEL = "asset:///testmode/progressive720.ts"
        const val MEMORY_CLASS_MB = 256
        const val TIMEOUT_MS = 45_000L
        const val SETTLED_MS = 1_000L
        const val POLL_MS = 50L
    }
}
