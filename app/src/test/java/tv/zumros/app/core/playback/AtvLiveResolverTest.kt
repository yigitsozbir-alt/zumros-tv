package tv.zumros.app.core.playback

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class AtvLiveResolverTest {

    @Test
    fun `resolves broadcaster metadata into a fresh signed HLS manifest`() = runTest {
        MockWebServer().use { server ->
            val responseNumber = AtomicInteger()
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse =
                    when (responseNumber.incrementAndGet()) {
                        1 -> MockResponse()
                            .setHeader("Content-Type", "application/json")
                            .setBody("""{"success":true,"IsGeoBlocked":false,"VideoMobileUrl":"https://media.example/live/index.m3u8"}""")
                        2 -> MockResponse()
                            .setHeader("Content-Type", "application/json")
                            .setBody("""{"Success":true,"Url":"https://media.example/live/index.m3u8?token=short-lived"}""")
                        else -> MockResponse().setResponseCode(500)
                    }
            }
            server.start()

            val resolver = AtvLiveResolver(
                client = OkHttpClient(),
                metadataUrl = server.url("/metadata").toString(),
                tokenUrl = server.url("/secure").toString(),
                playerUrl = "https://www.atv.com.tr/canli-yayin",
            )

            assertEquals("https://media.example/live/index.m3u8?token=short-lived", resolver.resolve())

            val metadataRequest = server.takeRequest()
            assertEquals("/metadata", metadataRequest.requestUrl?.encodedPath)
            assertEquals("https://www.atv.com.tr/canli-yayin", metadataRequest.getHeader("Referer"))
            assertEquals("application/json", metadataRequest.getHeader("Accept"))
            val tokenRequest = server.takeRequest()
            assertEquals("/secure", tokenRequest.requestUrl?.encodedPath)
            assertTrue(tokenRequest.requestUrl?.queryParameterNames?.contains("280757") == true)
            assertTrue(tokenRequest.requestUrl?.encodedQuery?.startsWith("280757&url=") == true)
            assertEquals("https://media.example/live/index.m3u8", tokenRequest.requestUrl?.queryParameter("url"))
        }
    }

    @Test
    fun `does not request a token for a geo blocked stream`() = runTest {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"success":true,"IsGeoBlocked":true}"""))
            val resolver = AtvLiveResolver(OkHttpClient(), server.url("/metadata").toString(), server.url("/secure").toString())
            val result = runCatching { resolver.resolve() }
            assertTrue(result.exceptionOrNull() is IOException)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `rejects an insecure signed address`() = runTest {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"success":true,"VideoUrl":"https://media.example/live/index.m3u8"}"""))
            server.enqueue(MockResponse().setBody("""{"Success":true,"Url":"http://media.example/live/index.m3u8"}"""))
            val resolver = AtvLiveResolver(OkHttpClient(), server.url("/metadata").toString(), server.url("/secure").toString())
            val result = runCatching { resolver.resolve() }
            assertTrue(result.exceptionOrNull() is IOException)
        }
    }
}
