package tv.zumros.app.core.xtream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import tv.zumros.app.core.playlist.PlaylistError

class XtreamAccountTest {

    private fun server(input: String): String =
        (XtreamAccount.validate(input, "user", "pass") as XtreamValidation.Valid).account.server

    private fun error(server: String, username: String = "user", password: String = "pass"): PlaylistError? =
        (XtreamAccount.validate(server, username, password) as? XtreamValidation.Invalid)?.error

    @Test
    fun `server addresses are completed and tidied`() {
        assertEquals("http://tv.example.com:8080", server("tv.example.com:8080"))
        assertEquals("https://tv.example.com", server(" https://tv.example.com/ "))
        assertEquals("http://tv.example.com:8080", server("http://tv.example.com:8080/player_api.php?username=a&password=b"))
        assertEquals("http://tv.example.com:8080", server("http://tv.example.com:8080/get.php?type=m3u_plus"))
        assertEquals("http://tv.example.com/panel", server("http://tv.example.com/panel/"))
    }

    @Test
    fun `unusable server addresses are rejected with a clear error`() {
        assertEquals(PlaylistError.InvalidServer, error(""))
        assertEquals(PlaylistError.InvalidServer, error("ftp://tv.example.com"))
        assertEquals(PlaylistError.InvalidServer, error("http://"))
        assertEquals(PlaylistError.InvalidServer, error("tv example.com"))
    }

    @Test
    fun `username and password are required and may not contain spaces or line breaks`() {
        assertEquals(PlaylistError.MissingUsername, error("tv.example.com", username = "  "))
        assertEquals(PlaylistError.MissingPassword, error("tv.example.com", password = ""))
        assertEquals(PlaylistError.InvalidCredentialCharacters, error("tv.example.com", username = "two words"))
        assertEquals(PlaylistError.InvalidCredentialCharacters, error("tv.example.com", password = "line\nbreak"))
    }

    @Test
    fun `surrounding spaces from the on-screen keyboard are dropped`() {
        val account = (XtreamAccount.validate("tv.example.com", " user ", " pass ") as XtreamValidation.Valid).account

        assertEquals("user", account.username)
        assertEquals("pass", account.password)
    }

    @Test
    fun `the password never appears in the account's text form`() {
        val account = XtreamAccount("http://tv.example.com", "user", "s3cret")

        assertFalse(account.toString().contains("s3cret"))
    }

    @Test
    fun `api urls carry the sign-in as encoded query parameters`() {
        val account = XtreamAccount("http://tv.example.com:8080/panel", "us&er", "p@ss word")

        assertEquals(
            "http://tv.example.com:8080/panel/player_api.php?username=us%26er&password=p%40ss%20word&action=get_live_streams",
            account.apiUrl("get_live_streams").toString(),
        )
    }

    @Test
    fun `stream placeholders resolve to the account's live stream urls`() {
        val account = XtreamAccount("http://tv.example.com:8080", "user", "a/b?c", XtreamOutput.HLS)

        assertEquals("http://tv.example.com:8080/live/user/a%2Fb%3Fc/123.m3u8", account.streamUrl(XtreamPlaylist.placeholder("123")))
        assertEquals(
            "http://tv.example.com:8080/live/user/a%2Fb%3Fc/123.ts",
            account.copy(output = XtreamOutput.TS).streamUrl("xtream:///live/123"),
        )
    }

    @Test
    fun `the alternate address is the same stream in the other format the account declared`() {
        val account = XtreamAccount("http://tv.example.com:8080", "user", "pass", XtreamOutput.HLS, alternateOutput = XtreamOutput.TS)

        assertEquals("http://tv.example.com:8080/live/user/pass/123.ts", account.alternateStreamUrl("xtream:///live/123"))
        assertNull(account.copy(alternateOutput = null).alternateStreamUrl("xtream:///live/123"))
        assertNull(account.copy(alternateOutput = XtreamOutput.HLS).alternateStreamUrl("xtream:///live/123"))
        assertNull(account.alternateStreamUrl("https://live.example.com/live/1.ts"))
    }

    @Test
    fun `anything but a well-formed placeholder resolves to nothing`() {
        val account = XtreamAccount("http://tv.example.com", "user", "pass")

        assertNull(account.streamUrl("https://live.example.com/live/1.ts"))
        assertNull(account.streamUrl("xtream:///live/../1"))
        assertNull(account.streamUrl("xtream:///vod/1"))
        assertNull(account.streamUrl("xtream:///live/"))
    }
}
