package tv.zumros.app.core.playback

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.ArrayDeque

class AtvLiveResolverTest {

    @Test
    fun `resolves broadcaster metadata into a fresh signed HLS manifest`() = runTest {
        val (client, requests) = clientWithResponses(
            """{"success":true,"IsGeoBlocked":false,"VideoMobileUrl":"https://media.example/live/index.m3u8"}""",
            """{"Success":true,"Url":"https://media.example/live/index.m3u8?token=short-lived"}""",
        )
        val resolver = AtvLiveResolver(
            client = client,
            metadataUrl = "https://mock.example/metadata",
            tokenUrl = "https://mock.example/secure",
            playerUrl = "https://www.atv.com.tr/canli-yayin",
        )

        assertEquals("https://media.example/live/index.m3u8?token=short-lived", resolver.resolve())

        assertEquals(2, requests.size)
        assertEquals("/metadata", requests[0].url.encodedPath)
        assertEquals("https://www.atv.com.tr/canli-yayin", requests[0].header("Referer"))
        assertEquals("application/json", requests[0].header("Accept"))
        assertEquals("/secure", requests[1].url.encodedPath)
        assertTrue(requests[1].url.queryParameterNames.contains("280757"))
        assertTrue(requests[1].url.encodedQuery?.startsWith("280757&url=") == true)
        assertEquals("https://media.example/live/index.m3u8", requests[1].url.queryParameter("url"))
    }

    @Test
    fun `does not request a token for a geo blocked stream`() = runTest {
        val (client, requests) = clientWithResponses(
            """{"success":true,"IsGeoBlocked":true}""",
        )
        val resolver = AtvLiveResolver(client, "https://mock.example/metadata", "https://mock.example/secure")
        val result = runCatching { resolver.resolve() }
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(1, requests.size)
    }

    @Test
    fun `rejects an insecure signed address`() = runTest {
        val (client, requests) = clientWithResponses(
            """{"success":true,"VideoUrl":"https://media.example/live/index.m3u8"}""",
            """{"Success":true,"Url":"http://media.example/live/index.m3u8"}""",
        )
        val resolver = AtvLiveResolver(client, "https://mock.example/metadata", "https://mock.example/secure")
        val result = runCatching { resolver.resolve() }
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(2, requests.size)
    }

    private fun clientWithResponses(vararg bodies: String): Pair<OkHttpClient, MutableList<Request>> {
        val responses = ArrayDeque(bodies.toList())
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request
                val body = responses.removeFirstOrNull() ?: error("Unexpected request: ${request.url}")
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        return client to requests
    }
}
