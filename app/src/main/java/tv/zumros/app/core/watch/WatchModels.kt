package tv.zumros.app.core.watch

/** Someone as a room, a friend list or an invitation names them. */
data class Person(val userId: String, val name: String)

data class RoomMember(val userId: String, val name: String, val owner: Boolean, val online: Boolean = false)

/**
 * What a room knows of its channel: a name and, where the playlist has one, the guide id. Never
 * an address, a source or a sign-in: every member finds the channel in their own list.
 */
data class RoomChannel(val name: String, val tvgId: String? = null)

data class Room(
    val id: String,
    val name: String,
    val ownerId: String,
    /** Everyone in the room may change its channel, not only its owner. */
    val everyoneChooses: Boolean,
    val expiresAt: Long,
    val channel: RoomChannel?,
    /** Grows with every change of the channel. */
    val rev: Long,
    val channelBy: String?,
    val members: List<RoomMember>,
    /** Known to the owner only. */
    val invited: List<Person> = emptyList(),
) {
    fun mayChoose(userId: String?): Boolean = everyoneChooses || userId == ownerId

    fun nameOf(userId: String?): String? = members.firstOrNull { it.userId == userId }?.name

    companion object {
        const val SEATS = 8
    }
}

data class RoomInvite(val roomId: String, val from: Person)

/** The one open room this account sits in, and the invitations that wait for an answer. */
data class MyRooms(val room: Room? = null, val invites: List<RoomInvite> = emptyList())

data class MyFriends(
    val friends: List<Person> = emptyList(),
    /** Asked to be friends and wait for this account's answer. */
    val incoming: List<Person> = emptyList(),
    /** When this account's friend code ends, on whatever device it was made; null without one. */
    val codeExpiresAt: Long? = null,
)

data class FriendCode(val code: String, val expiresAt: Long)

data class ChatMessage(val id: String, val userId: String, val text: String, val at: Long, val clientMsgId: String)

/** What the server says over a room's connection (`docs/api.md` §4.5). */
sealed interface RoomEvent {
    data class Hello(val you: String, val serverTime: Long, val room: Room, val messages: List<ChatMessage>) : RoomEvent

    /** The room as it is now, without who else was invited. */
    data class Changed(val room: Room) : RoomEvent
    data class Chat(val message: ChatMessage) : RoomEvent
    data class Reaction(val userId: String, val emoji: String) : RoomEvent
    data class ChannelChanged(val channel: RoomChannel, val rev: Long, val userId: String) : RoomEvent
    data class Refused(val code: String, val clientMsgId: String?) : RoomEvent
}

/** The reactions the server takes, in the order they are shown. */
val REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "👏", "🔥", "⚽")
