package tv.zumros.app.core.watch

import tv.zumros.app.core.json.Json

/** The server's side of a room's connection, as a test plays it. */
class FakeRoomConnector : RoomConnector {

    inner class Line(val roomId: String, private val listener: RoomConnector.Listener) : RoomConnector.Connection {
        val sent = mutableListOf<String>()
        var closed = false
            private set

        override fun send(text: String): Boolean {
            if (closed) return false
            sent += text
            return true
        }

        override fun close() {
            closed = true
        }

        fun says(message: Map<String, Any?>) = listener.onText(Json.write(message))
        fun saysPong() = listener.onText("pong")
        fun ends(code: Int) = listener.onEnded(code)
        fun hello(room: Room, you: String = "me", serverTime: Long = 0, messages: List<Map<String, Any?>> = emptyList()) =
            says(mapOf("type" to "hello", "you" to you, "serverTime" to serverTime, "room" to roomJson(room), "messages" to messages))

        fun room(room: Room) = says(mapOf("type" to "room", "room" to roomJson(room)))
        fun chat(id: String, userId: String, text: String, at: Long, clientMsgId: String = "c-$id") =
            says(mapOf("type" to "chat") + message(id, userId, text, at, clientMsgId))
    }

    val lines = mutableListOf<Line>()
    val line: Line get() = lines.last()

    override fun open(roomId: String, listener: RoomConnector.Listener): RoomConnector.Connection = Line(roomId, listener).also { lines += it }

    companion object {
        fun message(id: String, userId: String, text: String, at: Long, clientMsgId: String = "c-$id"): Map<String, Any?> =
            mapOf("id" to id, "userId" to userId, "text" to text, "at" to at, "clientMsgId" to clientMsgId)

        fun roomJson(room: Room): Map<String, Any?> = mapOf(
            "id" to room.id,
            "name" to room.name,
            "ownerId" to room.ownerId,
            "controlMode" to if (room.everyoneChooses) "members" else "owner",
            "expiresAt" to room.expiresAt,
            "channel" to room.channel?.let { c -> mapOf("name" to c.name) + (c.tvgId?.let { mapOf("tvgId" to it) } ?: emptyMap()) },
            "rev" to room.rev,
            "channelBy" to room.channelBy,
            "members" to room.members.map {
                mapOf("userId" to it.userId, "name" to it.name, "role" to if (it.owner) "owner" else "member", "online" to it.online)
            },
        )
    }
}

fun room(
    channel: RoomChannel? = null,
    rev: Long = 0,
    by: String? = null,
    everyoneChooses: Boolean = true,
    ownerId: String = "owner",
    id: String = "room-1",
    expiresAt: Long = 1_000_000,
    online: Set<String> = emptySet(),
) = Room(
    id = id,
    name = "Cuma gecesi",
    ownerId = ownerId,
    everyoneChooses = everyoneChooses,
    expiresAt = expiresAt,
    channel = channel,
    rev = rev,
    channelBy = by,
    members = listOf("owner" to "Deniz", "me" to "Ece").map { (userId, name) -> RoomMember(userId, name, userId == ownerId, userId in online) },
)
