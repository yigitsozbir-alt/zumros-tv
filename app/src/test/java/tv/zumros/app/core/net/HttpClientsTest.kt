package tv.zumros.app.core.net

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpClientsTest {

    private val clients = HttpClients(OkHttpClient())

    @Test
    fun `the playlist download may take minutes in all, but must keep moving`() {
        val playlist = clients.playlist
        assertEquals(HttpClients.CONNECT_TIMEOUT_MS, playlist.connectTimeoutMillis.toLong())
        assertEquals(HttpClients.PLAYLIST_READ_TIMEOUT_MS, playlist.readTimeoutMillis.toLong())
        assertEquals(HttpClients.PLAYLIST_CALL_TIMEOUT_MS, playlist.callTimeoutMillis.toLong())
    }

    @Test
    fun `a live stream has no deadline in all, since it never ends, and its own read timeout`() {
        val stream = clients.stream
        assertEquals(HttpClients.CONNECT_TIMEOUT_MS, stream.connectTimeoutMillis.toLong())
        assertEquals(HttpClients.STREAM_READ_TIMEOUT_MS, stream.readTimeoutMillis.toLong())
        assertEquals(0, stream.callTimeoutMillis)
    }

    @Test
    fun `signing a stream is a few small answers the viewer waits for, so it has a short deadline in all`() {
        val signing = clients.signing
        assertEquals(HttpClients.CONNECT_TIMEOUT_MS, signing.connectTimeoutMillis.toLong())
        assertEquals(HttpClients.SIGNING_READ_TIMEOUT_MS, signing.readTimeoutMillis.toLong())
        assertEquals(HttpClients.SIGNING_CALL_TIMEOUT_MS, signing.callTimeoutMillis.toLong())
        assertTrue(HttpClients.SIGNING_CALL_TIMEOUT_MS > HttpClients.CONNECT_TIMEOUT_MS)
        assertTrue(HttpClients.SIGNING_CALL_TIMEOUT_MS < HttpClients.PLAYLIST_CALL_TIMEOUT_MS)
    }

    @Test
    fun `neither timeout is aggressive`() {
        assertTrue(HttpClients.STREAM_READ_TIMEOUT_MS >= 10_000)
        assertTrue(HttpClients.PLAYLIST_READ_TIMEOUT_MS >= HttpClients.STREAM_READ_TIMEOUT_MS)
        assertTrue(HttpClients.CONNECT_TIMEOUT_MS >= 10_000)
    }

    @Test
    fun `both share one connection pool and dispatcher, so connections to a provider are reused, not doubled`() {
        assertSame(clients.playlist.connectionPool, clients.stream.connectionPool)
        assertSame(clients.playlist.dispatcher, clients.stream.dispatcher)
        assertSame(clients.playlist.connectionPool, clients.signing.connectionPool)
        assertSame(clients.playlist.dispatcher, clients.signing.dispatcher)
    }
}
