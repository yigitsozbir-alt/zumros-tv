package tv.zumros.app.core.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException

class StreamFailureTest {

    @Test
    fun `the http status and a retry-after in seconds are kept`() {
        val failure = StreamFailures.of(null, 503, mapOf("retry-after" to listOf("12")))

        assertEquals(503, failure.httpStatus)
        assertEquals(12_000L, failure.retryAfterMs)
    }

    @Test
    fun `a retry-after that is a date, or nonsense, is ignored`() {
        assertNull(StreamFailures.of(null, 503, mapOf("Retry-After" to listOf("Wed, 21 Oct 2026 07:28:00 GMT"))).retryAfterMs)
        assertNull(StreamFailures.of(null, 503, mapOf("Retry-After" to listOf("-5"))).retryAfterMs)
        assertNull(StreamFailures.of(null, 503, emptyMap()).retryAfterMs)
    }

    @Test
    fun `a reset or a cut-off response is a dropped connection, wherever it is in the cause chain`() {
        assertTrue(StreamFailures.of(IOException(SocketException("Connection reset")), null, emptyMap()).connectionDropped)
        assertTrue(StreamFailures.of(SocketException("Connection reset by peer"), null, emptyMap()).connectionDropped)
        assertTrue(StreamFailures.of(IOException("unexpected end of stream on http://tv.example.com/..."), null, emptyMap()).connectionDropped)
        assertTrue(StreamFailures.of(IOException(EOFException()), null, emptyMap()).connectionDropped)
    }

    @Test
    fun `a connection that could not be made, or timed out, was not dropped`() {
        assertFalse(StreamFailures.of(ConnectException("Connection refused"), null, emptyMap()).connectionDropped)
        assertFalse(StreamFailures.of(SocketTimeoutException("timeout"), null, emptyMap()).connectionDropped)
        assertFalse(StreamFailures.of(null, null, emptyMap()).connectionDropped)
    }

    @Test
    fun `a failure never prints the server's response headers`() {
        val failure = StreamFailures.of(null, 403, mapOf("Set-Cookie" to listOf("session=s3cret")))
        assertFalse(failure.toString().contains("s3cret"))
    }
}
