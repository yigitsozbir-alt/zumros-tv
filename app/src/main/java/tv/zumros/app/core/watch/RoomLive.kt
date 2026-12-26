package tv.zumros.app.core.watch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tv.zumros.app.core.json.Json

enum class LiveStatus { CONNECTING, OPEN, LOST, ENDED }

/** Why this device no longer follows the room. */
enum class RoomEnding { CLOSED, EXPIRED, REMOVED, REPLACED, SESSION }

enum class LineState { SENT, SENDING, REFUSED, TOO_FAST, FAILED }

data class ChatLine(val id: String, val clientMsgId: String, val userId: String, val text: String, val at: Long, val state: LineState)

data class ShownReaction(val key: Long, val userId: String, val emoji: String)

data class RoomLiveState(
    val status: LiveStatus = LiveStatus.CONNECTING,
    val ending: RoomEnding? = null,
    val room: Room? = null,
    val you: String? = null,
    val lines: List<ChatLine> = emptyList(),
    val reactions: List<ShownReaction> = emptyList(),
    /** True for a moment after the server asked for fewer reactions. */
    val slow: Boolean = false,
)

/**
 * This device's live connection to one room. It reconnects by itself, keeps what was said while
 * the connection was away and sends it once, and stops for good when the room says so.
 * Everything happens on [scope]'s dispatcher, which must be a single thread.
 */
class RoomLive(
    val roomId: String,
    private val connector: RoomConnector,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val newId: () -> String,
) {
    private val _state = MutableStateFlow(RoomLiveState())
    val state: StateFlow<RoomLiveState> = _state.asStateFlow()

    private val timers = HashMap<String, Job>()
    private var connection: RoomConnector.Connection? = null

    /** Counts the connections, so a word from one that was given up is not heard. */
    private var generation = 0
    private var attempt = 0
    private var reactionKey = 0L

    /** The server's clock minus this device's. */
    private var skewMs = 0L

    fun start() {
        if (connection != null || _state.value.status == LiveStatus.ENDED) return
        attempt = 0
        _state.update { it.copy(status = if (it.room == null) LiveStatus.CONNECTING else LiveStatus.LOST) }
        connect()
    }

    fun stop() {
        drop()
        _state.update { if (it.status == LiveStatus.ENDED) it else it.copy(status = LiveStatus.LOST) }
    }

    /** Tries again now, not at the next attempt; checks a connection that looks open. */
    fun wake() {
        when (_state.value.status) {
            LiveStatus.OPEN -> ping()
            LiveStatus.LOST, LiveStatus.CONNECTING -> if (timers.containsKey(RETRY)) connect()
            LiveStatus.ENDED -> Unit
        }
    }

    fun say(text: String) {
        val id = newId()
        val line = ChatLine("local-$id", id, _state.value.you.orEmpty(), text, clock() + skewMs, LineState.SENDING)
        _state.update { it.copy(lines = (it.lines + line).takeLast(MAX_LINES)) }
        transmit(line)
    }

    fun react(emoji: String) {
        val now = _state.value
        if (now.status == LiveStatus.OPEN && !now.slow) put(mapOf("type" to "reaction", "emoji" to emoji))
    }

    /** False when the room could not be told: the connection is away. */
    fun choose(channel: RoomChannel, ifRev: Long): Boolean {
        if (_state.value.status != LiveStatus.OPEN) return false
        val message = LinkedHashMap<String, Any?>()
        message["type"] = "channel"
        message["name"] = channel.name
        channel.tvgId?.let { message["tvgId"] = it }
        message["ifRev"] = ifRev
        return put(message)
    }

    /** What an HTTP answer said about the room, until the room's own message arrives. */
    fun setRoom(room: Room) {
        _state.update { if (it.room == null || room.rev >= it.room.rev) it.copy(room = room.withPresenceOf(it.room)) else it }
    }

    private fun connect() {
        drop()
        val mine = ++generation
        connection = connector.open(
            roomId,
            object : RoomConnector.Listener {
                override fun onText(text: String) {
                    scope.launch { if (mine == generation) receive(text) }
                }

                override fun onEnded(code: Int) {
                    scope.launch { if (mine == generation) ended(code) }
                }
            },
        )
        // A connection may open and then say nothing at all.
        after(OPENING, OPENING_MS) { ended(RoomConnector.LOST) }
    }

    private fun drop() {
        generation++
        timers.values.forEach(Job::cancel)
        timers.clear()
        connection?.close()
        connection = null
        _state.update { if (it.reactions.isEmpty() && !it.slow) it else it.copy(reactions = emptyList(), slow = false) }
    }

    private fun ended(code: Int) {
        drop()
        val ending = when (code) {
            RoomConnector.SESSION -> RoomEnding.SESSION
            RoomConnector.NOT_A_MEMBER -> RoomEnding.REMOVED
            RoomConnector.REPLACED -> RoomEnding.REPLACED
            RoomConnector.ROOM_CLOSED -> {
                val expiresAt = _state.value.room?.expiresAt
                if (expiresAt != null && expiresAt <= clock() + skewMs) RoomEnding.EXPIRED else RoomEnding.CLOSED
            }
            else -> null
        }
        if (ending != null) {
            _state.update { it.copy(status = LiveStatus.ENDED, ending = ending) }
            return
        }
        _state.update { it.copy(status = if (it.room == null) LiveStatus.CONNECTING else LiveStatus.LOST) }
        val wait = if (code == RoomConnector.TOO_MANY) RETRY_MS.last() else RETRY_MS[attempt.coerceAtMost(RETRY_MS.lastIndex)]
        attempt++
        after(RETRY, wait) { connect() }
    }

    private fun receive(text: String) {
        cancel(PONG)
        if (text == "pong") return
        when (val event = WatchJson.event(text) ?: return) {
            is RoomEvent.Hello -> {
                cancel(OPENING)
                attempt = 0
                skewMs = event.serverTime - clock()
                val sent = event.messages.map { it.asLine() }
                val known = sent.mapTo(HashSet()) { it.clientMsgId }
                val waiting = _state.value.lines
                    .filter { it.state != LineState.SENT && it.clientMsgId !in known }
                    .map { it.copy(userId = event.you) }
                _state.update { it.copy(status = LiveStatus.OPEN, room = event.room, you = event.you, lines = sent + waiting) }
                waiting.filter { it.state == LineState.SENDING }.forEach(::transmit)
                keepAlive()
            }
            is RoomEvent.Changed -> _state.update { it.copy(room = event.room) }
            is RoomEvent.Chat -> {
                val line = event.message.asLine()
                cancel(echo(line.clientMsgId))
                _state.update { state ->
                    val others = state.lines.filterNot { it.id == line.id || it.clientMsgId == line.clientMsgId }
                    // Sent messages in the server's order; the ones still on their way stay last.
                    state.copy(lines = (others + line).sortedWith(compareBy({ it.state != LineState.SENT }, { it.at })).takeLast(MAX_LINES))
                }
            }
            is RoomEvent.Reaction -> {
                val key = ++reactionKey
                _state.update { it.copy(reactions = (it.reactions + ShownReaction(key, event.userId, event.emoji)).takeLast(MAX_REACTIONS)) }
                after("reaction-$key", REACTION_MS) { _state.update { s -> s.copy(reactions = s.reactions.filter { it.key != key }) } }
            }
            is RoomEvent.ChannelChanged -> _state.update {
                val room = it.room
                if (room == null || event.rev < room.rev) it else it.copy(room = room.copy(channel = event.channel, rev = event.rev, channelBy = event.userId))
            }
            is RoomEvent.Refused -> refused(event)
        }
    }

    private fun refused(event: RoomEvent.Refused) {
        val tooFast = event.code == "rate_limited"
        if (event.clientMsgId != null) {
            cancel(echo(event.clientMsgId))
            mark(event.clientMsgId, if (tooFast) LineState.TOO_FAST else LineState.REFUSED)
        } else if (tooFast) {
            _state.update { it.copy(slow = true) }
            after(SLOW, SLOW_MS) { _state.update { it.copy(slow = false) } }
        }
    }

    private fun transmit(line: ChatLine) {
        if (_state.value.status != LiveStatus.OPEN) return // Sent after the next hello.
        put(mapOf("type" to "chat", "text" to line.text, "clientMsgId" to line.clientMsgId))
        after(echo(line.clientMsgId), ECHO_MS) { mark(line.clientMsgId, LineState.FAILED) }
    }

    private fun mark(clientMsgId: String, state: LineState) = _state.update { now ->
        now.copy(lines = now.lines.map { if (it.clientMsgId == clientMsgId && it.state != LineState.SENT) it.copy(state = state) else it })
    }

    private fun keepAlive() {
        after(PING, PING_MS) {
            ping()
            keepAlive()
        }
    }

    /** A connection the network dropped silently still looks open; no answer means it is gone. */
    private fun ping() {
        if (timers.containsKey(PONG)) return
        connection?.send("ping")
        after(PONG, PONG_MS) {
            _state.update { it.copy(status = LiveStatus.LOST) }
            connect()
        }
    }

    private fun put(message: Map<String, Any?>): Boolean = connection?.send(Json.write(message)) == true

    private fun after(name: String, ms: Long, run: () -> Unit) {
        timers.remove(name)?.cancel()
        timers[name] = scope.launch {
            delay(ms)
            timers.remove(name)
            run()
        }
    }

    private fun cancel(name: String) {
        timers.remove(name)?.cancel()
    }

    private fun ChatMessage.asLine() = ChatLine(id, clientMsgId, userId, text, at, LineState.SENT)

    private fun echo(clientMsgId: String) = "echo-$clientMsgId"

    private companion object {
        const val RETRY = "retry"
        const val OPENING = "opening"
        const val PING = "ping"
        const val PONG = "pong"
        const val SLOW = "slow"
        val RETRY_MS = longArrayOf(1_000, 2_000, 4_000, 8_000, 15_000)

        /** From the first attempt to reach the server to the room's greeting. */
        const val OPENING_MS = 15_000L
        const val PING_MS = 25_000L
        const val PONG_MS = 8_000L
        const val ECHO_MS = 10_000L
        const val REACTION_MS = 1_600L
        const val SLOW_MS = 3_000L
        const val MAX_REACTIONS = 6
        const val MAX_LINES = 200
    }
}

/** An HTTP answer does not say who is online; what the live connection said last still holds. */
private fun Room.withPresenceOf(before: Room?): Room {
    if (before == null || before.id != id) return this
    val online = before.members.filter { it.online }.mapTo(HashSet()) { it.userId }
    return copy(members = members.map { if (it.userId in online) it.copy(online = true) else it })
}
