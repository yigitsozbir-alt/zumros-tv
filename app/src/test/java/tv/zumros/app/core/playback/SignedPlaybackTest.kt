package tv.zumros.app.core.playback

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.zumros.app.core.playback.SigningFailure.Kind
import tv.zumros.app.core.playback.SigningFailure.Stage

/**
 * A channel whose address the broadcaster's services sign: it is signed as each load starts,
 * signed anew when the stream refuses an expired signature, and never mixed up with the
 * channel the viewer has moved to.
 */
class SignedPlaybackTest {

    private val factory = FakePlaybackEngineFactory()
    private val policy = RecoveryPolicy()

    private val signedChannel = PlaybackRequest(
        id = "id:signed",
        url = METADATA,
        type = StreamType.UNKNOWN,
        logLabel = "#1",
        headers = mapOf("Referer" to REFERER),
        tokenUrl = TOKEN,
    )
    private val ownAddress = StreamAlternative(METADATA, StreamType.UNKNOWN, mapOf("Referer" to REFERER), tokenUrl = TOKEN)
    private val plainChannel = PlaybackRequest(id = "id:plain", url = PLAIN, type = StreamType.HLS)

    private fun TestScope.controller(
        signer: StreamSigner?,
        recovery: RecoveryPolicy = policy,
        onPlayed: (PlaybackRequest) -> Unit = {},
    ): PlayerController =
        PlayerController(factory, backgroundScope, recovery = recovery, onPlayed = onPlayed, clock = { testScheduler.currentTime }, signer = signer)
            .also { it.start() }

    private fun TestScope.wait(ms: Long = 0) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private val loaded get() = factory.current.loads.map { it.url }

    private fun refused(status: Int) =
        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS, StreamFailure(httpStatus = status))

    private fun PlayerController.failure(): PlaybackStatus.Failed {
        val status = state.value.status
        assertTrue("expected a failure, got $status", status is PlaybackStatus.Failed)
        return status as PlaybackStatus.Failed
    }

    private fun signed(url: String, fresh: Boolean = true) = SignResult.Signed(url, fresh)

    @Test
    fun `a signed channel plays the address its services signed, as HLS, and keeps its own address`() = runTest {
        val signer = FakeStreamSigner()
        val played = mutableListOf<PlaybackRequest>()
        val controller = controller(signer, onPlayed = { played += it })

        controller.play(signedChannel)
        wait()
        assertEquals(listOf(ownAddress), signer.asked)
        assertTrue(loaded.isEmpty())
        assertEquals(PlaybackStatus.Preparing, controller.state.value.status)

        signer.answer(signed(SIGNED_1))
        wait()
        val load = factory.current.loads.single()
        assertEquals(SIGNED_1, load.url)
        assertEquals(StreamType.HLS, load.type)
        assertEquals(mapOf("Referer" to REFERER), load.headers)

        factory.events.onReady()
        factory.firstFrame()
        assertEquals(PlaybackStatus.Playing, controller.state.value.status)
        assertEquals(METADATA, controller.state.value.request!!.url)
        // What is saved as the last channel never holds the signed address.
        assertEquals(listOf(signedChannel), played)
    }

    @Test
    fun `the channel playing before stops while the next is signed, and its late events are ignored`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(plainChannel)
        factory.events.onReady()
        val stops = factory.current.stops

        controller.play(signedChannel)
        wait()
        assertEquals(stops + 1, factory.current.stops)

        factory.events.onReady()
        factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)
        assertEquals(PlaybackStatus.Preparing, controller.state.value.status)
        assertFalse(controller.state.value.recovering)
    }

    @Test
    fun `a channel left while it was being signed is never loaded`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()

        controller.play(plainChannel)
        wait()

        assertEquals(1, signer.cancelled)
        assertEquals(listOf(PLAIN), loaded)
        assertEquals(plainChannel, controller.state.value.request)
    }

    @Test
    fun `a late answer for a channel left is dropped, even from a signer that ignores cancellation`() = runTest {
        val signer = FakeStreamSigner(ignoresCancellation = true)
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()
        controller.play(plainChannel)
        wait()

        signer.answer(signed(SIGNED_1))
        wait()

        assertEquals(listOf(PLAIN), loaded)
        assertEquals(plainChannel, controller.state.value.request)
    }

    @Test
    fun `an answer a cancelled signer gives anyway is dropped`() = runTest {
        val signer = FakeStreamSigner(answersWhenCancelled = SignResult.Failed(SigningFailure(Stage.TOKEN, Kind.NETWORK)))
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()

        controller.play(plainChannel)
        wait()
        factory.events.onReady()

        assertEquals(1, signer.cancelled)
        assertEquals(listOf(PLAIN), loaded)
        assertEquals(PlaybackStatus.Playing, controller.state.value.status)
        assertFalse(controller.state.value.recovering)
    }

    @Test
    fun `a reused signature the stream refuses is signed anew at once`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()
        signer.answer(signed(SIGNED_1, fresh = false))
        wait()

        refused(403)
        wait()

        assertEquals(listOf(ownAddress), signer.forgotten)
        assertEquals(2, signer.asked.size)
        signer.answer(signed(SIGNED_2))
        wait()
        assertEquals(listOf(SIGNED_1, SIGNED_2), loaded)
        factory.events.onReady()
        assertEquals(PlaybackStatus.Playing, controller.state.value.status)
    }

    @Test
    fun `a signature that expires while the channel plays is renewed`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()
        signer.answer(signed(SIGNED_1))
        wait()
        factory.events.onReady()
        factory.firstFrame()
        wait(12 * HOUR_MS)

        refused(410)
        wait()
        signer.answer(signed(SIGNED_2))
        wait()

        assertEquals(listOf(SIGNED_1, SIGNED_2), loaded)
        assertEquals(PlaybackStatus.Buffering, controller.state.value.status)
        assertTrue(controller.state.value.played)
        factory.events.onReady()
        assertEquals(PlaybackStatus.Playing, controller.state.value.status)
    }

    @Test
    fun `a fresh signature refused before it plays is the broadcaster's answer`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()
        signer.answer(signed(SIGNED_1))
        wait()

        refused(403)
        wait(10 * 60_000)

        val failure = controller.failure()
        assertEquals(PlaybackError.NOT_AUTHORIZED, failure.error)
        assertEquals("sign.stream.http.403", failure.detail)
        assertEquals(1, signer.asked.size)
        assertEquals(listOf(ownAddress), signer.forgotten)
    }

    @Test
    fun `a fresh signature whose stream is not found shows the channel as unavailable`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()
        signer.answer(signed(SIGNED_1))
        wait()

        refused(404)
        wait(10 * 60_000)

        val failure = controller.failure()
        assertEquals(PlaybackError.CHANNEL_UNAVAILABLE, failure.error)
        assertEquals("sign.stream.http.404", failure.detail)
    }

    @Test
    fun `signing anew is limited within a window`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer, policy.copy(signingRenewals = 2, signingRenewalWindowMs = 10 * 60_000))
        controller.play(signedChannel)
        wait()

        repeat(2) {
            signer.answer(signed(SIGNED_1, fresh = false))
            wait()
            refused(403)
            wait()
        }
        signer.answer(signed(SIGNED_1, fresh = false))
        wait()
        refused(403)
        wait(10 * 60_000)

        val failure = controller.failure()
        assertEquals(PlaybackError.NOT_AUTHORIZED, failure.error)
        assertEquals("sign.stream.renewals", failure.detail)
        assertEquals(3, signer.asked.size)
    }

    @Test
    fun `each signing failure shows its own error, keeps its own code and is retried as it deserves`() = runTest {
        data class Case(val failure: SigningFailure, val error: PlaybackError, val signings: Int)
        val transient = 1 + policy.retryDelaysMs.size
        val cases = listOf(
            Case(SigningFailure(Stage.METADATA, Kind.REGION_BLOCKED), PlaybackError.REGION_BLOCKED, 1),
            Case(SigningFailure(Stage.METADATA, Kind.HTTP, 404), PlaybackError.CHANNEL_UNAVAILABLE, 1),
            Case(SigningFailure(Stage.METADATA, Kind.INSECURE), PlaybackError.UNEXPECTED_RESPONSE, 1),
            Case(SigningFailure(Stage.METADATA, Kind.HTTP, 403), PlaybackError.NOT_AUTHORIZED, 2),
            Case(SigningFailure(Stage.TOKEN, Kind.HTTP, 401), PlaybackError.NOT_AUTHORIZED, 2),
            Case(SigningFailure(Stage.TOKEN, Kind.NOT_SUCCESSFUL), PlaybackError.NOT_AUTHORIZED, 2),
            Case(SigningFailure(Stage.METADATA, Kind.NOT_SUCCESSFUL), PlaybackError.CHANNEL_UNAVAILABLE, 2),
            Case(SigningFailure(Stage.TOKEN, Kind.INVALID_JSON), PlaybackError.UNEXPECTED_RESPONSE, 2),
            Case(SigningFailure(Stage.METADATA, Kind.TOO_LARGE), PlaybackError.UNEXPECTED_RESPONSE, 2),
            Case(SigningFailure(Stage.METADATA, Kind.NO_STREAM_ADDRESS), PlaybackError.UNEXPECTED_RESPONSE, 2),
            Case(SigningFailure(Stage.TOKEN, Kind.INVALID_SIGNED_ADDRESS), PlaybackError.UNEXPECTED_RESPONSE, 2),
            Case(SigningFailure(Stage.TOKEN, Kind.HTTP, 400), PlaybackError.UNEXPECTED_RESPONSE, 2),
            Case(SigningFailure(Stage.TOKEN, Kind.HTTP, 503), PlaybackError.SERVER_BUSY, transient),
            Case(SigningFailure(Stage.METADATA, Kind.HTTP, 500), PlaybackError.SERVER_BUSY, transient),
            Case(SigningFailure(Stage.METADATA, Kind.NETWORK), PlaybackError.NO_CONNECTION, transient),
            Case(SigningFailure(Stage.TOKEN, Kind.TIMEOUT), PlaybackError.NO_CONNECTION, transient),
        )
        for (case in cases) {
            val signer = FakeStreamSigner()
            // No start timeout: each answer below comes only after a minute.
            val controller = controller(signer, policy.copy(startTimeoutMs = 0))
            controller.play(signedChannel)
            wait()
            while (signer.waiting > 0) {
                signer.answer(SignResult.Failed(case.failure))
                wait(60_000)
            }

            val failure = controller.failure()
            assertEquals("${case.failure}", case.error, failure.error)
            assertEquals("${case.failure}", case.failure.code, failure.detail)
            assertEquals("${case.failure}", case.signings, signer.asked.size)
            assertTrue("${case.failure}", factory.current.loads.isEmpty())
            controller.stop()
        }
    }

    @Test
    fun `a busy service is asked again no sooner than the usual wait for a busy server`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()

        signer.answer(SignResult.Failed(SigningFailure(Stage.TOKEN, Kind.HTTP, 503)))
        wait(PlaybackErrors.BUSY_WAIT_DEFAULT_MS - 1)
        assertEquals(1, signer.asked.size)
        wait(1)
        assertEquals(2, signer.asked.size)
        assertEquals(PlaybackStatus.Preparing, controller.state.value.status)
    }

    @Test
    fun `Retry after a failure signs again`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()
        signer.answer(SignResult.Failed(SigningFailure(Stage.METADATA, Kind.REGION_BLOCKED)))
        wait()
        assertEquals(PlaybackError.REGION_BLOCKED, controller.failure().error)

        controller.retry()
        wait()

        assertEquals(2, signer.asked.size)
        signer.answer(signed(SIGNED_1))
        wait()
        assertEquals(listOf(SIGNED_1), loaded)
        assertNull((controller.state.value.status as? PlaybackStatus.Failed))
    }

    @Test
    fun `an update of the playing channel's lineup neither signs nor loads it again`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()
        signer.answer(signed(SIGNED_1))
        wait()
        factory.events.onReady()

        controller.replaceRequest(signedChannel.copy(), restart = false)
        controller.replaceRequest(signedChannel.copy(alternatives = listOf(StreamAlternative(BACKUP, StreamType.HLS))), restart = false)
        wait(60_000)

        assertEquals(1, signer.asked.size)
        assertEquals(listOf(SIGNED_1), loaded)
        assertEquals(PlaybackStatus.Playing, controller.state.value.status)
        assertEquals(2, controller.state.value.addresses)
    }

    @Test
    fun `an update while the channel is being signed keeps the signing`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()

        controller.replaceRequest(signedChannel.copy(alternatives = listOf(StreamAlternative(BACKUP, StreamType.HLS))), restart = false)
        signer.answer(signed(SIGNED_1))
        wait()

        assertEquals(1, signer.asked.size)
        assertEquals(listOf(SIGNED_1), loaded)
    }

    @Test
    fun `stopping while signing cancels it, and starting again signs again`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()

        controller.stop()
        wait()
        assertEquals(1, signer.cancelled)

        controller.start()
        wait()
        assertEquals(2, signer.asked.size)
        signer.answer(signed(SIGNED_1))
        wait()
        assertEquals(listOf(SIGNED_1), loaded)
    }

    @Test
    fun `the start timeout covers the time spent signing`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()

        wait(policy.startTimeoutMs)
        assertEquals(1, signer.cancelled)
        assertTrue(controller.state.value.recovering)

        wait(policy.retryDelaysMs[0])
        assertEquals(2, signer.asked.size)
    }

    @Test
    fun `a network failure of the signed stream signs it again without dropping the signature`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()
        signer.answer(signed(SIGNED_1))
        wait()
        factory.events.onReady()

        factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)
        wait(policy.retryDelaysMs[0])

        assertEquals(2, signer.asked.size)
        assertTrue(signer.forgotten.isEmpty())
    }

    @Test
    fun `a signed stream that is not HLS is not tried in another format`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel)
        wait()
        signer.answer(signed(SIGNED_1))
        wait()

        factory.events.onError(MediaErrorCodes.PARSING_CONTAINER_UNSUPPORTED)
        wait(60_000)

        assertEquals(listOf(SIGNED_1), loaded)
        assertEquals(PlaybackError.UNSUPPORTED_STREAM, controller.failure().error)
    }

    @Test
    fun `the channel's other addresses play as they are once its signed address fails`() = runTest {
        val signer = FakeStreamSigner()
        val controller = controller(signer)
        controller.play(signedChannel.copy(alternatives = listOf(StreamAlternative(BACKUP, StreamType.HLS))))
        wait()

        signer.answer(SignResult.Failed(SigningFailure(Stage.METADATA, Kind.REGION_BLOCKED)))
        wait(policy.switchDelayMs)

        assertEquals(listOf(BACKUP), loaded)
        assertEquals(1, signer.asked.size)
        assertEquals("id:signed", controller.state.value.request!!.id)
    }

    @Test
    fun `without a signer a signed address can't play`() = runTest {
        val controller = controller(signer = null)
        controller.play(signedChannel)
        wait()

        assertEquals(PlaybackError.UNSUPPORTED_STREAM, controller.failure().error)
        assertTrue(loaded.isEmpty())
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
        const val METADATA = "https://player.example.com/getvideo/site-id/video-id"
        const val TOKEN = "https://token.example.com/secure?123456"
        const val REFERER = "https://www.example.com/"
        const val SIGNED_1 = "https://cdn.example.com/live/channel.m3u8?e=1&st=first&sid=a"
        const val SIGNED_2 = "https://cdn.example.com/live/channel.m3u8?e=2&st=second&sid=b"
        const val PLAIN = "https://plain.example.com/live.m3u8"
        const val BACKUP = "https://backup.example.com/live.m3u8"
    }
}
