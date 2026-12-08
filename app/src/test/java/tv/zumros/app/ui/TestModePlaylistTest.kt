package tv.zumros.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.zumros.app.core.playback.StreamType
import tv.zumros.app.core.playlist.M3uParseResult
import tv.zumros.app.core.playlist.M3uParser
import java.io.File

/** The debug-only built-in playlist must cover playable streams and each error state. */
class TestModePlaylistTest {

    private fun playlistFile(): File {
        val relative = "src/debug/assets/testmode/playlist.m3u"
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            listOf(File(dir, relative), File(dir, "app/$relative")).firstOrNull { it.isFile }?.let { return it }
            dir = dir.parentFile
        }
        error("test playlist not found from ${System.getProperty("user.dir")}")
    }

    @Test
    fun `built-in test playlist parses with asset URLs only`() {
        val result = playlistFile().bufferedReader().use { M3uParser(MainViewModel.TEST_MODE_SCHEMES).parse(it) }
        val channels = (result as M3uParseResult.ChannelList).playlist.channels

        assertEquals(5, channels.size)
        assertTrue(channels.all { it.streamUrl.startsWith("asset:///testmode/") })
        assertEquals(
            listOf(StreamType.HLS, StreamType.PROGRESSIVE, StreamType.PROGRESSIVE, StreamType.UNSUPPORTED, StreamType.HLS),
            channels.map { StreamType.infer(it.streamUrl) },
        )
        assertEquals(listOf(false, false, false, false, true), channels.map { it.drmProtected })
    }

    @Test
    fun `built-in test playlist is rejected where only network URLs are allowed`() {
        val result = playlistFile().bufferedReader().use { M3uParser().parse(it) }
        assertEquals(0, (result as M3uParseResult.ChannelList).playlist.channels.size)
    }
}
