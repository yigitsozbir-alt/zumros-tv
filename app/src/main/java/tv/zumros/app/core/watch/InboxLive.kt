package tv.zumros.app.core.watch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Opens the connection on which the server says that something is new; [InboxLive] decides when. */
interface InboxConnector {
    fun openInbox(listener: RoomConnector.Listener): RoomConnector.Connection
}

/**
 * Word of an invitation the moment it is made, while the app is on screen. The server never says
 * what is new, only that something is; [onNews] asks for it, also after the connection was away.
 * Where it cannot stand, the app looks for news as it did without it.
 * Everything happens on [scope]'s dispatcher, which must be a single thread.
 */
class InboxLive(private val connector: InboxConnector, private val scope: CoroutineScope, private val onNews: () -> Unit) {
    private val timers = Timers(scope)
    private var connection: RoomConnector.Connection? = null
    private var open = false
    private var attempt = 0

    /** Counts the connections, so a word from one that was given up is not heard. */
    private var generation = 0

    fun start() {
        if (connection != null || RETRY in timers) return
        attempt = 0
        connect()
    }

    fun stop() = drop()

    /** The network is back: tries now, not at the next attempt, and checks a connection that looks open. */
    fun wake() {
        if (RETRY in timers) connect() else if (open) ping()
    }

    private fun connect() {
        drop()
        val mine = generation
        // A connection may open and then say nothing at all.
        timers.after(OPENING, OPENING_MS) { ended(RoomConnector.LOST) }
        val opened = connector.openInbox(
            object : RoomConnector.Listener {
                override fun onText(text: String) {
                    scope.launch { if (mine == generation) receive(text) }
                }

                override fun onEnded(code: Int) {
                    scope.launch { if (mine == generation) ended(code) }
                }
            },
        )
        // It may have been refused on the spot.
        if (mine == generation) connection = opened else opened.close()
    }

    private fun drop() {
        generation++
        timers.cancelAll()
        connection?.close()
        connection = null
        open = false
    }

    private fun receive(text: String) {
        timers.cancel(PONG)
        if (text == "pong") {
            // It has held for a while: its loss will be a new one.
            attempt = 0
            return
        }
        when (WatchJson.type(text)) {
            "hello" -> {
                timers.cancel(OPENING)
                open = true
                keepAlive()
                onNews()
            }
            "changed" -> onNews()
        }
    }

    private fun ended(code: Int) {
        drop()
        when (code) {
            // A server from before this connection, or newer devices in its place: until the next start, none.
            RoomConnector.NOT_A_MEMBER, RoomConnector.REPLACED -> return
            // Signed out: what is asked now is answered so, and the whole app learns it.
            RoomConnector.SESSION -> onNews()
        }
        val patient = code == RoomConnector.SESSION || code == RoomConnector.TOO_MANY
        val wait = if (patient) RETRY_MS.last() else RETRY_MS[attempt.coerceAtMost(RETRY_MS.lastIndex)]
        attempt++
        timers.after(RETRY, wait) { connect() }
    }

    private fun keepAlive() {
        timers.after(PING, PING_MS) {
            ping()
            keepAlive()
        }
    }

    /** A connection the network dropped silently still looks open; no answer means it is gone. */
    private fun ping() {
        if (PONG in timers) return
        connection?.send("ping")
        timers.after(PONG, PONG_MS) { ended(RoomConnector.LOST) }
    }

    private companion object {
        const val RETRY = "retry"
        const val OPENING = "opening"
        const val PING = "ping"
        const val PONG = "pong"

        /** Nobody waits for this connection, so a server that is away is soon left in peace. */
        val RETRY_MS = longArrayOf(2_000, 5_000, 15_000, 60_000, 300_000)

        /** From the first attempt to reach the server to its greeting. */
        const val OPENING_MS = 15_000L

        /** Often enough that no router or proxy on the way takes the connection for a dead one. */
        const val PING_MS = 45_000L
        const val PONG_MS = 8_000L
    }
}
