package tv.zumros.app.core.playlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader

class M3uParserTest {

    private fun parse(text: String, baseUrl: String? = null, parser: M3uParser = M3uParser()): Playlist {
        val result = parser.parse(StringReader(text), baseUrl)
        assertTrue("expected a channel list, got $result", result is M3uParseResult.ChannelList)
        return (result as M3uParseResult.ChannelList).playlist
    }

    @Test
    fun `parses name logo group stream url and epg metadata`() {
        val playlist = parse(
            """
            #EXTM3U url-tvg="https://epg.example.com/guide.xml.gz"
            #EXTINF:-1 tvg-id="news.example" tvg-name="News HD" tvg-logo="https://img.example.com/news.png" group-title="News",News Channel
            https://live.example.com/news/index.m3u8
            """.trimIndent(),
        )

        assertEquals(listOf("https://epg.example.com/guide.xml.gz"), playlist.epgUrls)
        val channel = playlist.channels.single()
        assertEquals("News Channel", channel.name)
        assertEquals("News", channel.group)
        assertEquals("https://img.example.com/news.png", channel.logoUrl)
        assertEquals("https://live.example.com/news/index.m3u8", channel.streamUrl)
        assertEquals("news.example", channel.tvgId)
        assertEquals("News HD", channel.tvgName)
        assertEquals(1, channel.number)
        assertEquals("id:news.example", channel.key)
    }

    @Test
    fun `reads every epg header variant and splits comma separated lists`() {
        val playlist = parse(
            """
            #EXTM3U x-tvg-url="https://a.example.com/a.xml,https://b.example.com/b.xml" tvg-url="https://c.example.com/c.xml"
            #EXTINF:-1,One
            https://live.example.com/1.m3u8
            """.trimIndent(),
        )
        assertEquals(
            listOf("https://a.example.com/a.xml", "https://b.example.com/b.xml", "https://c.example.com/c.xml"),
            playlist.epgUrls,
        )
    }

    @Test
    fun `title may contain commas and quoted attributes may contain commas`() {
        val playlist = parse(
            """
            #EXTM3U
            #EXTINF:-1 group-title="News, Weather" tvg-name="A, B",Morning, Noon and Night
            https://live.example.com/a.m3u8
            """.trimIndent(),
        )
        val channel = playlist.channels.single()
        assertEquals("Morning, Noon and Night", channel.name)
        assertEquals("News, Weather", channel.group)
        assertEquals("A, B", channel.tvgName)
    }

    @Test
    fun `apostrophes in bare values do not hide the title`() {
        val playlist = parse(
            """
            #EXTINF:-1 tvg-name=Rock'n'Roll,Rock Channel
            https://live.example.com/rock.m3u8
            """.trimIndent(),
        )
        assertEquals("Rock Channel", playlist.channels.single().name)
    }

    @Test
    fun `handles byte order mark and windows line endings`() {
        val playlist = parse("\uFEFF#EXTM3U\r\n#EXTINF:-1,First\r\nhttps://live.example.com/1.ts\r\n\r\n")
        assertEquals("First", playlist.channels.single().name)
        assertEquals("https://live.example.com/1.ts", playlist.channels.single().streamUrl)
    }

    @Test
    fun `parses without an EXTM3U header`() {
        val playlist = parse("#EXTINF:-1,Only\nhttp://live.example.com/only.ts\n")
        assertEquals(1, playlist.size)
    }

    @Test
    fun `skips malformed entries without failing the playlist`() {
        val playlist = parse(
            """
            #EXTM3U
            #EXTINF:-1,Missing URL
            #EXTINF:-1,Bad scheme
            rtmp://live.example.com/app/stream
            #EXTINF:-1,Spaces in URL
            https://live.example.com/a b.m3u8
            #EXTINF:-1,Good
            https://live.example.com/good.m3u8
            not a url at all
            #EXTINF:-1,Trailing without URL
            """.trimIndent(),
        )
        assertEquals(listOf("Good"), playlist.channels.map { it.name })
        assertEquals(5, playlist.skippedEntries)
    }

    @Test
    fun `falls back to tvg-name and then to an empty name`() {
        val playlist = parse(
            """
            #EXTINF:-1 tvg-name="From Attribute",
            https://live.example.com/1.m3u8
            #EXTINF:-1,
            https://live.example.com/2.m3u8
            """.trimIndent(),
        )
        assertEquals(listOf("From Attribute", ""), playlist.channels.map { it.name })
    }

    @Test
    fun `uses EXTGRP when group-title is absent`() {
        val playlist = parse(
            """
            #EXTINF:-1,With extgrp
            #EXTGRP:Sports
            https://live.example.com/1.m3u8
            #EXTGRP:Ignored
            #EXTINF:-1 group-title="Explicit",With group title
            https://live.example.com/2.m3u8
            """.trimIndent(),
        )
        assertEquals(listOf("Sports", "Explicit"), playlist.channels.map { it.group })
    }

    @Test
    fun `keeps request headers from vlc options and pipe suffixes`() {
        val playlist = parse(
            """
            #EXTINF:-1,Vlc
            #EXTVLCOPT:http-user-agent=TestAgent/1.0
            #EXTVLCOPT:http-referrer=https://www.example.com/
            https://live.example.com/1.m3u8
            #EXTINF:-1,Pipe
            https://live.example.com/2.m3u8|User-Agent=PipeAgent&Referer=https://ref.example.com/
            """.trimIndent(),
        )
        val (vlc, pipe) = playlist.channels
        assertEquals("TestAgent/1.0", vlc.userAgent)
        assertEquals("https://www.example.com/", vlc.referrer)
        assertEquals("https://live.example.com/2.m3u8", pipe.streamUrl)
        assertEquals("PipeAgent", pipe.userAgent)
        assertEquals("https://ref.example.com/", pipe.referrer)
    }

    @Test
    fun `marks kodi license properties as drm protected`() {
        val playlist = parse(
            """
            #KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha
            #EXTINF:-1,Protected
            https://live.example.com/p.mpd
            #EXTINF:-1,Clear
            https://live.example.com/c.m3u8
            """.trimIndent(),
        )
        assertEquals(listOf(true, false), playlist.channels.map { it.drmProtected })
    }

    @Test
    fun `resolves relative urls against the playlist url`() {
        val playlist = parse(
            "#EXTINF:-1,Relative\nstreams/one.m3u8\n",
            baseUrl = "https://lists.example.com/tv/list.m3u",
        )
        assertEquals("https://lists.example.com/tv/streams/one.m3u8", playlist.channels.single().streamUrl)
    }

    @Test
    fun `rejects relative urls without a base and invalid logo urls`() {
        val playlist = parse(
            """
            #EXTINF:-1,Relative
            streams/one.m3u8
            #EXTINF:-1 tvg-logo="javascript:alert(1)",Absolute
            https://live.example.com/a.m3u8
            """.trimIndent(),
        )
        assertEquals(listOf("Absolute"), playlist.channels.map { it.name })
        assertNull(playlist.channels.single().logoUrl)
    }

    @Test
    fun `channel keys are unique and prefer unique tvg ids`() {
        val playlist = parse(
            """
            #EXTINF:-1 tvg-id="dup",A
            https://live.example.com/a.m3u8
            #EXTINF:-1 tvg-id="dup",B
            https://live.example.com/b.m3u8
            #EXTINF:-1 tvg-id="solo",C
            https://live.example.com/c.m3u8
            #EXTINF:-1,D
            https://live.example.com/d.m3u8
            #EXTINF:-1,D again
            https://live.example.com/d.m3u8
            """.trimIndent(),
        )
        val keys = playlist.channels.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals("url:https://live.example.com/a.m3u8", keys[0])
        assertEquals("id:solo", keys[2])
        assertEquals("url:https://live.example.com/d.m3u8#2", keys[4])
        assertEquals(2, playlist.indexOfKey("id:solo"))
        assertEquals(-1, playlist.indexOfKey("id:missing"))
    }

    @Test
    fun `numbers channels in playlist order`() {
        val text = (1..5).joinToString("\n") { "#EXTINF:-1,C$it\nhttps://live.example.com/$it.m3u8" }
        assertEquals(listOf(1, 2, 3, 4, 5), parse(text).channels.map { it.number })
    }

    @Test
    fun `stops at the channel limit and reports truncation`() {
        val text = (1..10).joinToString("\n") { "#EXTINF:-1,C$it\nhttps://live.example.com/$it.m3u8" }
        val playlist = parse(text, parser = M3uParser(maxChannels = 3))
        assertEquals(3, playlist.size)
        assertTrue(playlist.truncated)
    }

    @Test
    fun `exactly reaching the limit is not truncation`() {
        val text = (1..3).joinToString("\n") { "#EXTINF:-1,C$it\nhttps://live.example.com/$it.m3u8" } + "\n#EXTM3U\n"
        assertFalse(parse(text, parser = M3uParser(maxChannels = 3)).truncated)
    }

    @Test
    fun `skips overlong lines`() {
        val longUrl = "https://live.example.com/" + "a".repeat(200)
        val playlist = parse(
            "#EXTINF:-1,Long\n$longUrl\n#EXTINF:-1,Short\nhttps://live.example.com/s.m3u8\n",
            parser = M3uParser(maxLineLength = 100),
        )
        assertEquals(listOf("Short"), playlist.channels.map { it.name })
        assertEquals(1, playlist.skippedEntries)
    }

    @Test
    fun `detects an hls master playlist`() {
        val result = M3uParser().parse(
            StringReader(
                """
                #EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
                hd/index.m3u8
                """.trimIndent(),
            ),
        )
        assertEquals(M3uParseResult.HlsStream, result)
    }

    @Test
    fun `detects an hls media playlist`() {
        val result = M3uParser().parse(
            StringReader("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6.0,\nsegment0.ts\n"),
        )
        assertEquals(M3uParseResult.HlsStream, result)
    }

    @Test
    fun `allows asset urls only when explicitly permitted`() {
        val text = "#EXTINF:-1,Asset\nasset:///testmode/pattern.ts\n"
        assertEquals(0, parse(text).size)
        assertEquals(1, parse(text, parser = M3uParser(StreamUrls.NETWORK_SCHEMES + "asset")).size)
    }

    @Test
    fun `empty input yields an empty playlist`() {
        val playlist = parse("")
        assertEquals(0, playlist.size)
        assertEquals(0, playlist.skippedEntries)
    }

    @Test
    fun `attribute names are case insensitive`() {
        val attributes = M3uParser.parseAttributes("""-1 TVG-ID="x" Group-Title='y' tvg-chno=7""")
        assertEquals("x", attributes["tvg-id"])
        assertEquals("y", attributes["group-title"])
        assertEquals("7", attributes["tvg-chno"])
    }

    @Test
    fun `reads the playlist's own channel numbers and ignores invalid ones`() {
        val playlist = parse(
            """
            #EXTM3U
            #EXTINF:-1 tvg-chno="101",A
            https://live.example.com/a.m3u8
            #EXTINF:-1 channel-number="7",B
            https://live.example.com/b.m3u8
            #EXTINF:-1 tvg-chno="x7",C
            https://live.example.com/c.m3u8
            #EXTINF:-1 tvg-chno="0",D
            https://live.example.com/d.m3u8
            #EXTINF:-1 tvg-chno="100000",E
            https://live.example.com/e.m3u8
            #EXTINF:-1,F
            https://live.example.com/f.m3u8
            """.trimIndent(),
        )

        assertEquals(listOf(101, 7, null, null, null, null), playlist.channels.map { it.chno })
        assertEquals(listOf(1, 2, 3, 4, 5, 6), playlist.channels.map { it.number })
    }

    @Test
    fun `reads the token service of an entry the broadcaster signs`() {
        val playlist = parse(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="Signed.example" zumros-token-url="https://token.example.com/secure?123456",Signed
            #EXTVLCOPT:http-referrer=https://www.example.com/
            https://player.example.com/getvideo/site-id/video-id
            #EXTINF:-1,Plain
            https://live.example.com/plain.m3u8
            """.trimIndent(),
        )

        val (signed, plain) = playlist.channels
        assertEquals("https://player.example.com/getvideo/site-id/video-id", signed.streamUrl)
        assertEquals("https://token.example.com/secure?123456", signed.tokenUrl)
        assertEquals("https://www.example.com/", signed.referrer)
        assertEquals("id:Signed.example", signed.key)
        assertNull(plain.tokenUrl)
    }

    @Test
    fun `skips an entry the broadcaster would sign over plain http or with a broken token service`() {
        val playlist = parse(
            """
            #EXTINF:-1 zumros-token-url="http://token.example.com/secure",Plain token service
            https://player.example.com/getvideo/a/b
            #EXTINF:-1 zumros-token-url="not an address",Broken token service
            https://player.example.com/getvideo/c/d
            #EXTINF:-1 zumros-token-url="https://token.example.com/secure",Plain metadata
            http://player.example.com/getvideo/e/f
            #EXTINF:-1 zumros-token-url="https://token.example.com/secure",Fine
            https://player.example.com/getvideo/g/h
            """.trimIndent(),
        )

        assertEquals(listOf("Fine"), playlist.channels.map { it.name })
        assertEquals(3, playlist.skippedEntries)
    }
}
