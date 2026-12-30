package tv.zumros.app.core.watch

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tv.zumros.app.core.remote.ApiClient
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class RoomSocketTest {

    private val server = MockWebServer()
    private val client = OkHttpClient()
    private val heard = LinkedBlockingQueue<Any>()
    private val listener = object : RoomConnector.Listener {
        override fun onText(text: String) = heard.put(text)
        override fun onEnded(code: Int) = heard.put(code)
    }

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        client.dispatcher.executorService.shutdown()
    }

    private fun socket(): RoomSocket {
        val api = ApiClient(client, token = { "zt1_test" }, allowCleartext = true)
        val root = server.url("/api/v1").toString().toHttpUrl()
        return RoomSocket(client) { roomId -> api.liveRoom(root, roomId) }
    }

    private fun heard(): Any? = heard.poll(10, TimeUnit.SECONDS)

    @Test
    fun wordsPassBothWaysAndTheTokenTravelsInAHeaderOnly() {
        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        webSocket.send("$text back")
                        webSocket.close(4408, "replaced")
                    }
                },
            ),
        )
        val connection = socket().open("room-1", listener)
        assertTrue(connection.send("ping"))
        assertEquals("ping back", heard())
        assertEquals(RoomConnector.REPLACED, heard())
        assertNull("an ending is told once", heard.poll(300, TimeUnit.MILLISECONDS))
        val request = server.takeRequest()
        assertEquals("/api/v1/rooms/room-1/live", request.path)
        assertEquals("Bearer zt1_test", request.getHeader("Authorization"))
        assertFalse(connection.send("late"))
    }

    @Test
    fun aRefusedHandshakeMeansWhatTheCloseCodeWouldHave() {
        val meaning = mapOf(
            401 to RoomConnector.SESSION,
            404 to RoomConnector.NOT_A_MEMBER,
            409 to RoomConnector.ROOM_CLOSED,
            429 to RoomConnector.TOO_MANY,
            503 to RoomConnector.LOST,
        )
        for ((status, code) in meaning) {
            server.enqueue(MockResponse().setResponseCode(status).setBody("""{"error":{"code":"x"}}"""))
            socket().open("room-1", listener)
            assertEquals("HTTP $status", code, heard())
        }
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        socket().open("room-1", listener)
        assertEquals(RoomConnector.LOST, heard())
    }

    @Test
    fun theConnectionForNewsHasTheTokenInAHeaderToo() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {}))
        val api = ApiClient(client, token = { "zt1_test" }, allowCleartext = true)
        val connection = client.openLive(api.liveInbox(server.url("/api/v1").toString().toHttpUrl()), listener)
        val request = server.takeRequest(10, TimeUnit.SECONDS)
        assertEquals("/api/v1/me/live", request?.path)
        assertEquals("Bearer zt1_test", request?.getHeader("Authorization"))
        connection.close()
    }

    @Test
    fun withoutAnAccountNothingIsOpened() {
        RoomSocket(client) { null }.open("room-1", listener)
        assertEquals(RoomConnector.SESSION, heard())
        assertEquals(0, server.requestCount)
    }
}
