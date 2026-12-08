package tv.zumros.app.core.playlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamUrlsTest {

    private val network = StreamUrls.NETWORK_SCHEMES

    @Test
    fun `accepts http and https urls with a host`() {
        assertEquals("http://live.example.com/a.ts", StreamUrls.resolve("http://live.example.com/a.ts", null, network))
        assertEquals("https://live.example.com:8443/a", StreamUrls.resolve("https://live.example.com:8443/a", null, network))
    }

    @Test
    fun `rejects other schemes, missing hosts, whitespace and garbage`() {
        assertNull(StreamUrls.resolve("ftp://live.example.com/a.ts", null, network))
        assertNull(StreamUrls.resolve("file:///sdcard/a.ts", null, network))
        assertNull(StreamUrls.resolve("http:///a.ts", null, network))
        assertNull(StreamUrls.resolve("https://live.example.com/a b", null, network))
        assertNull(StreamUrls.resolve("::::", null, network))
        assertNull(StreamUrls.resolve("", null, network))
    }

    @Test
    fun `scheme check is case insensitive`() {
        assertEquals("HTTPS://live.example.com/a", StreamUrls.resolve("HTTPS://live.example.com/a", null, network))
    }

    @Test
    fun `splits a pipe header suffix`() {
        val parsed = StreamUrls.parse("https://live.example.com/a.m3u8|user-agent=UA&referrer=https://r.example.com/", null, network)
        assertEquals("https://live.example.com/a.m3u8", parsed?.url)
        assertEquals("UA", parsed?.userAgent)
        assertEquals("https://r.example.com/", parsed?.referrer)
    }

    @Test
    fun `redaction keeps only scheme and host`() {
        assertEquals(
            "https://live.example.com/…",
            StreamUrls.redact("https://live.example.com/user/secret-token/stream.m3u8?key=abc"),
        )
        assertEquals("<invalid url>", StreamUrls.redact("http://exa mple.com"))
    }
}
