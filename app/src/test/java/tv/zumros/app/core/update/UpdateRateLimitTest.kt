package tv.zumros.app.core.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import tv.zumros.app.core.update.TestReleaseKeys.sign

/**
 * GitHub refusing the updater's requests, as "Rate limits for the REST API" documents it, from
 * the answer through the downloader and the feed to what the update flow is told: a refused
 * question is [UpdateLookup.Unreachable], which keeps the app as it is (closed behind an update,
 * or open), and never [UpdateLookup.UpToDate], which would lift a mandatory update.
 */
class UpdateRateLimitTest {

    private val server = MockWebServer()
    private val downloader = UpdateDownloader(OkHttpClient(), Dispatchers.Unconfined)
    private val feed = UpdateFeed("example-owner/example-app")
    private val base = "https://github.com/example-owner/example-app/releases/download/v0.2.0"
    private val certificate = "cd".repeat(32)

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    /** The feed asks GitHub's own addresses; the test's server answers each at its path. */
    private suspend fun lookup(): UpdateLookup =
        feed.lookup(InstalledApp(versionCode = 1, signers = setOf(certificate), releaseKey = TestReleaseKeys.release.public)) { url ->
            downloader.text(server.url(url.toHttpUrl().encodedPath).toString(), UpdateFeed.MAX_JSON_BYTES)
        }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json; charset=utf-8").setBody(body)

    private val release = json(
        """{"tag_name": "v0.2.0", "assets": [""" +
            """{"name": "update.json", "browser_download_url": "$base/update.json"},""" +
            """{"name": "update.json.sig", "browser_download_url": "$base/update.json.sig"},""" +
            """{"name": "app-release.apk", "browser_download_url": "$base/app-release.apk"}]}""",
    )

    private val manifestText = """{"tag": "v0.2.0", "versionCode": 2, "versionName": "0.2.0", "sha256": "${"ab".repeat(32)}",""" +
        """ "certificateSha256": "$certificate", "apk": "app-release.apk"}"""
    private val manifest = json(manifestText)
    private val signature = MockResponse().setHeader("Content-Type", "application/octet-stream").setBody(sign(manifestText))

    private fun primaryRateLimit(code: Int) = json(
        """{"message":"API rate limit exceeded for 203.0.113.7. (But here's the good news: Authenticated """ +
            """requests get a higher rate limit. Check out the documentation for more details.)",""" +
            """"documentation_url":"https://docs.github.com/rest/overview/rate-limits-for-the-rest-api"}""",
    ).setResponseCode(code)
        .setHeader("x-ratelimit-limit", "60")
        .setHeader("x-ratelimit-remaining", "0")
        .setHeader("x-ratelimit-used", "60")
        .setHeader("x-ratelimit-reset", "1797456662")
        .setHeader("x-ratelimit-resource", "core")

    private fun secondaryRateLimit(code: Int) = json(
        """{"message":"You have exceeded a secondary rate limit. Please wait a few minutes before you try again.",""" +
            """"documentation_url":"https://docs.github.com/rest/overview/rate-limits-for-the-rest-api#about-secondary-rate-limits"}""",
    ).setResponseCode(code)
        .setHeader("retry-after", "60")
        .setHeader("x-ratelimit-remaining", "37")

    private fun refusals() = listOf(403, 429).flatMap { listOf(primaryRateLimit(it), secondaryRateLimit(it)) }

    @Test
    fun `a refused question for the latest release is unreachable, never up to date`() = runTest {
        for (refusal in refusals()) {
            server.enqueue(refusal)
            assertEquals(UpdateLookup.Unreachable, lookup())
        }
        assertEquals(4, server.requestCount)
        assertEquals("/repos/example-owner/example-app/releases/latest", server.takeRequest().path)
    }

    @Test
    fun `a refused manifest is unreachable, never up to date`() = runTest {
        for (refusal in refusals()) {
            server.enqueue(release)
            server.enqueue(refusal)
            assertEquals(UpdateLookup.Unreachable, lookup())
        }
        assertEquals(8, server.requestCount)
    }

    @Test
    fun `a refused signature is unreachable, never up to date`() = runTest {
        for (refusal in refusals()) {
            server.enqueue(release)
            server.enqueue(manifest)
            server.enqueue(refusal)
            assertEquals(UpdateLookup.Unreachable, lookup())
        }
        assertEquals(12, server.requestCount)
    }

    @Test
    fun `the update is offered once GitHub answers again`() = runTest {
        server.enqueue(primaryRateLimit(403))
        assertEquals(UpdateLookup.Unreachable, lookup())

        server.enqueue(release)
        server.enqueue(manifest)
        server.enqueue(signature)
        val found = lookup() as UpdateLookup.Available
        assertEquals(2L, found.offer.versionCode)
    }
}
