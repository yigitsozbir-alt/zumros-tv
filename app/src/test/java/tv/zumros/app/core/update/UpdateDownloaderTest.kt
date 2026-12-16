package tv.zumros.app.core.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UpdateDownloaderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()
    private val downloader = UpdateDownloader(OkHttpClient(), Dispatchers.Unconfined)
    private lateinit var directory: File
    private lateinit var target: File

    @Before
    fun setUp() {
        server.start()
        directory = folder.newFolder("updates")
        target = File(directory, "update.apk")
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun url(path: String = "/file") = server.url(path).toString()

    private fun bytes(size: Int) = ByteArray(size) { (it % 251).toByte() }

    private fun body(content: ByteArray) = MockResponse().setBody(Buffer().write(content))

    private fun chunked(content: ByteArray) = MockResponse().setChunkedBody(Buffer().write(content), 512)

    @Test
    fun `text within the limit is read`() = runTest {
        server.enqueue(MockResponse().setBody("""{"tag": "v0.2.0"}"""))
        assertEquals(FetchedText.Body("""{"tag": "v0.2.0"}"""), downloader.text(url(), maxBytes = 64))
    }

    @Test
    fun `text is asked for as an update client`() = runTest {
        server.enqueue(MockResponse().setBody("{}"))
        downloader.text(url("/latest"), maxBytes = 64)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/latest", request.path)
        assertEquals("application/vnd.github+json", request.getHeader("Accept"))
        assertEquals("ZUMROS-TV-Updater", request.getHeader("User-Agent"))
    }

    @Test
    fun `text of exactly the limit is read`() = runTest {
        server.enqueue(MockResponse().setBody("a".repeat(64)))
        assertEquals(FetchedText.Body("a".repeat(64)), downloader.text(url(), maxBytes = 64))
    }

    @Test
    fun `text declared longer than the limit is not read`() = runTest {
        server.enqueue(MockResponse().setBody("a".repeat(65)))
        assertEquals(FetchedText.Failed, downloader.text(url(), maxBytes = 64))
    }

    @Test
    fun `text that turns out longer than the limit is given up`() = runTest {
        server.enqueue(MockResponse().setChunkedBody("a".repeat(4_000), 512))
        assertEquals(FetchedText.Failed, downloader.text(url(), maxBytes = 1_000))
    }

    @Test
    fun `a file the server says is not there is told apart from one it could not give`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message": "Not Found"}"""))
        assertEquals(FetchedText.Absent, downloader.text(url(), maxBytes = 64))
        server.enqueue(MockResponse().setResponseCode(410))
        assertEquals(FetchedText.Absent, downloader.text(url(), maxBytes = 64))
    }

    @Test
    fun `a refused or busy server gives no text, to be asked again later`() = runTest {
        for (code in listOf(401, 403, 429, 500, 502, 503)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("rate limit"))
            assertEquals("HTTP $code", FetchedText.Failed, downloader.text(url(), maxBytes = 64))
        }
    }

    /**
     * GitHub's answer once an address has used up its hour of requests: 403 or 429, nothing
     * remaining and when the hour starts again, as "Rate limits for the REST API" documents it.
     */
    private fun primaryRateLimit(code: Int) = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json; charset=utf-8")
        .setHeader("x-ratelimit-limit", "60")
        .setHeader("x-ratelimit-remaining", "0")
        .setHeader("x-ratelimit-used", "60")
        .setHeader("x-ratelimit-reset", "1797456662")
        .setHeader("x-ratelimit-resource", "core")
        .setBody(
            """{"message":"API rate limit exceeded for 203.0.113.7. (But here's the good news: Authenticated """ +
                """requests get a higher rate limit. Check out the documentation for more details.)",""" +
                """"documentation_url":"https://docs.github.com/rest/overview/rate-limits-for-the-rest-api"}""",
        )

    /** GitHub's answer to too many requests too fast, whatever is left of the hour: 403 or 429, and how long to wait. */
    private fun secondaryRateLimit(code: Int) = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json; charset=utf-8")
        .setHeader("retry-after", "60")
        .setHeader("x-ratelimit-limit", "60")
        .setHeader("x-ratelimit-remaining", "37")
        .setHeader("x-ratelimit-used", "23")
        .setHeader("x-ratelimit-reset", "1797456662")
        .setHeader("x-ratelimit-resource", "core")
        .setBody(
            """{"message":"You have exceeded a secondary rate limit. Please wait a few minutes before you try again.",""" +
                """"documentation_url":"https://docs.github.com/rest/overview/rate-limits-for-the-rest-api#about-secondary-rate-limits"}""",
        )

    @Test
    fun `GitHub's rate limit answers give no text, though their body is short JSON`() = runTest {
        for (code in listOf(403, 429)) {
            server.enqueue(primaryRateLimit(code))
            assertEquals("primary limit, HTTP $code", FetchedText.Failed, downloader.text(url(), maxBytes = 64 * 1024))
            server.enqueue(secondaryRateLimit(code))
            assertEquals("secondary limit, HTTP $code", FetchedText.Failed, downloader.text(url(), maxBytes = 64 * 1024))
        }
    }

    @Test
    fun `GitHub's rate limit answers to a package download save nothing`() = runTest {
        for (code in listOf(403, 429)) {
            server.enqueue(primaryRateLimit(code))
            assertFalse("primary limit, HTTP $code", downloader.file(url(), target, maxBytes = 64 * 1024))
            server.enqueue(secondaryRateLimit(code))
            assertFalse("secondary limit, HTTP $code", downloader.file(url(), target, maxBytes = 64 * 1024))
        }
        assertEquals(emptyList<String>(), directory.list().orEmpty().toList())
    }

    @Test
    fun `an address that is not one gives no text and no file`() = runTest {
        assertEquals(FetchedText.Failed, downloader.text("not an address", maxBytes = 64))
        assertFalse(downloader.file("not an address", target, maxBytes = 64))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a dropped connection gives no text`() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        assertEquals(FetchedText.Failed, downloader.text(url(), maxBytes = 64))
    }

    @Test
    fun `a file within the limit is saved whole`() = runTest {
        val content = bytes(3_000)
        server.enqueue(body(content))
        assertTrue(downloader.file(url(), target, maxBytes = 4_096))
        assertArrayEquals(content, target.readBytes())
        assertEquals(listOf("update.apk"), directory.list()!!.toList())
    }

    @Test
    fun `a file is asked for as a package`() = runTest {
        server.enqueue(body(bytes(10)))
        downloader.file(url("/app-release.apk"), target, maxBytes = 4_096)
        val request = server.takeRequest()
        assertEquals("/app-release.apk", request.path)
        assertEquals("application/octet-stream", request.getHeader("Accept"))
    }

    @Test
    fun `a file is followed to where the release keeps it`() = runTest {
        val content = bytes(700)
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/storage/file"))
        server.enqueue(body(content))
        assertTrue(downloader.file(url(), target, maxBytes = 4_096))
        assertArrayEquals(content, target.readBytes())
    }

    @Test
    fun `a file of exactly the limit is saved`() = runTest {
        server.enqueue(chunked(bytes(4_096)))
        assertTrue(downloader.file(url(), target, maxBytes = 4_096))
        assertEquals(4_096L, target.length())
    }

    @Test
    fun `a file declared larger than the limit is not downloaded`() = runTest {
        server.enqueue(body(bytes(4_097)))
        assertFalse(downloader.file(url(), target, maxBytes = 4_096))
        assertEquals(emptyList<String>(), directory.list()!!.toList())
    }

    @Test
    fun `a file that turns out larger than the limit is given up and leaves nothing behind`() = runTest {
        server.enqueue(chunked(bytes(20_000)))
        assertFalse(downloader.file(url(), target, maxBytes = 4_096))
        assertEquals(emptyList<String>(), directory.list()!!.toList())
    }

    @Test
    fun `a refused download leaves nothing behind`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404).setBody("Not Found"))
        assertFalse(downloader.file(url(), target, maxBytes = 4_096))
        assertEquals(emptyList<String>(), directory.list()!!.toList())
    }

    @Test
    fun `a download cut short leaves nothing behind`() = runTest {
        server.enqueue(body(bytes(3_000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        assertFalse(downloader.file(url(), target, maxBytes = 4_096))
        assertEquals(emptyList<String>(), directory.list()!!.toList())
    }

    @Test
    fun `a failed download keeps the file an earlier one saved`() = runTest {
        target.writeText("earlier")
        server.enqueue(MockResponse().setResponseCode(500))
        assertFalse(downloader.file(url(), target, maxBytes = 4_096))
        assertEquals("earlier", target.readText())
    }

    @Test
    fun `a new download replaces the file an earlier one saved`() = runTest {
        target.writeText("earlier")
        val content = bytes(100)
        server.enqueue(body(content))
        assertTrue(downloader.file(url(), target, maxBytes = 4_096))
        assertArrayEquals(content, target.readBytes())
    }

    @Test
    fun `a download reports its progress up to the whole file`() = runTest {
        val content = bytes(300_000)
        server.enqueue(body(content))
        val reports = mutableListOf<DownloadProgress>()
        assertTrue(downloader.file(url(), target, maxBytes = 400_000, onProgress = reports::add))
        assertEquals(DownloadProgress(0, 300_000), reports.first())
        assertEquals(DownloadProgress(300_000, 300_000), reports.last())
        assertTrue(reports.size > 2)
        assertEquals(reports.map { it.received }.sorted(), reports.map { it.received })
        assertTrue(reports.all { it.total == 300_000L })
    }

    @Test
    fun `a download of unknown length reports what has arrived without a total`() = runTest {
        server.enqueue(chunked(bytes(100_000)))
        val reports = mutableListOf<DownloadProgress>()
        assertTrue(downloader.file(url(), target, maxBytes = 400_000, onProgress = reports::add))
        assertTrue(reports.all { it.total == null })
        assertEquals(100_000L, reports.last().received)
    }

    @Test
    fun `progress is reported in steps, not for every read`() = runTest {
        server.enqueue(chunked(bytes(1_000_000)))
        val reports = mutableListOf<DownloadProgress>()
        assertTrue(downloader.file(url(), target, maxBytes = 2_000_000, onProgress = reports::add))
        assertTrue("${reports.size} reports", reports.size <= 1_000_000 / UpdateDownloader.PROGRESS_STEP_BYTES + 2)
    }

    @Test
    fun `a download given up never reports more than the limit`() = runTest {
        server.enqueue(chunked(bytes(400_000)))
        val reports = mutableListOf<DownloadProgress>()
        assertFalse(downloader.file(url(), target, maxBytes = 200_000, onProgress = reports::add))
        assertTrue(reports.all { it.received <= 200_000 })
    }

    @Test
    fun `a cancelled download stops and leaves nothing behind`() = runTest {
        server.enqueue(body(bytes(300_000)))
        var download: Job? = null
        download = launch {
            downloader.file(url(), target, maxBytes = 400_000) { if (it.received > 0) download?.cancel() }
        }
        download.join()
        assertTrue(download.isCancelled)
        assertEquals(emptyList<String>(), directory.list()!!.toList())
    }

    @Test
    fun `a file is saved into a directory that does not exist yet`() = runTest {
        val fresh = File(File(directory, "new"), "update.apk")
        server.enqueue(body(bytes(10)))
        assertTrue(downloader.file(url(), fresh, maxBytes = 4_096))
        assertEquals(10L, fresh.length())
    }
}
