package tv.zumros.app.core.watch

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** Opens a room's live connection; [RoomLive] decides when, and what an ending means. */
interface RoomConnector {

    fun open(roomId: String, listener: Listener): Connection

    /** Called on any thread. */
    interface Listener {
        fun onText(text: String)

        /** Once, however it ended. [code] is the server's, or [LOST] when nothing was said. */
        fun onEnded(code: Int)
    }

    interface Connection {
        fun send(text: String): Boolean
        fun close()
    }

    companion object {
        const val LOST = 0
        const val SESSION = 4401
        const val NOT_A_MEMBER = 4404
        const val REPLACED = 4408
        const val ROOM_CLOSED = 4409
        const val TOO_MANY = 4429
    }
}

/** The connection over OkHttp. A refused handshake reads as the close code with the same meaning. */
class RoomSocket(private val client: OkHttpClient, private val request: (roomId: String) -> Request?) : RoomConnector {

    override fun open(roomId: String, listener: RoomConnector.Listener): RoomConnector.Connection {
        val request = request(roomId) ?: return NoConnection.also { listener.onEnded(RoomConnector.SESSION) }
        val socket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                private var ended = false

                override fun onMessage(webSocket: WebSocket, text: String) = listener.onText(text)

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(NORMAL, null)
                    end(code)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = end(code)

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = end(
                    when (response?.code) {
                        401 -> RoomConnector.SESSION
                        404 -> RoomConnector.NOT_A_MEMBER
                        409 -> RoomConnector.ROOM_CLOSED
                        429 -> RoomConnector.TOO_MANY
                        else -> RoomConnector.LOST
                    },
                )

                private fun end(code: Int) {
                    if (ended) return
                    ended = true
                    listener.onEnded(code)
                }
            },
        )
        return object : RoomConnector.Connection {
            override fun send(text: String): Boolean = socket.send(text)
            override fun close() {
                // A connection that is gone never answers a goodbye, so this one is not waited for.
                socket.close(NORMAL, null)
                socket.cancel()
            }
        }
    }

    private object NoConnection : RoomConnector.Connection {
        override fun send(text: String) = false
        override fun close() = Unit
    }

    private companion object {
        const val NORMAL = 1000
    }
}
