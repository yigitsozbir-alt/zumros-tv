package tv.zumros.app.core.watch

import tv.zumros.app.core.json.Json
import tv.zumros.app.core.json.JsonFormatException
import tv.zumros.app.core.json.asObject
import tv.zumros.app.core.json.bool
import tv.zumros.app.core.json.list
import tv.zumros.app.core.json.long
import tv.zumros.app.core.json.obj
import tv.zumros.app.core.json.string

/** Friends, rooms and a room's messages as the server writes them; anything else reads as null. */
internal object WatchJson {

    fun myRooms(body: Map<String, Any?>): MyRooms? {
        val invites = body.list("invites") ?: return null
        val room = body.obj("room")
        return MyRooms(
            room = if (room == null) null else room(room) ?: return null,
            invites = invites.mapNotNull { entry ->
                val invite = entry.asObject() ?: return@mapNotNull null
                RoomInvite(
                    roomId = invite.string("roomId") ?: return@mapNotNull null,
                    from = invite.obj("from")?.let(::person) ?: return@mapNotNull null,
                )
            },
        )
    }

    fun myFriends(body: Map<String, Any?>): MyFriends? = MyFriends(
        friends = people(body, "friends") ?: return null,
        incoming = people(body, "incoming") ?: return null,
        codeExpiresAt = body.long("codeExpiresAt"),
    )

    fun friendCode(body: Map<String, Any?>): FriendCode? =
        FriendCode(body.string("code") ?: return null, body.long("expiresAt") ?: return null)

    fun room(body: Map<String, Any?>): Room? {
        val owner = body.string("ownerId") ?: return null
        return Room(
            id = body.string("id") ?: return null,
            name = body.string("name") ?: return null,
            ownerId = owner,
            everyoneChooses = body.string("controlMode") == "members",
            expiresAt = body.long("expiresAt") ?: return null,
            channel = body.obj("channel")?.let(::channel),
            rev = body.long("rev") ?: return null,
            channelBy = body.string("channelBy"),
            members = (body.list("members") ?: return null).mapNotNull { entry ->
                val member = entry.asObject() ?: return@mapNotNull null
                val person = person(member) ?: return@mapNotNull null
                RoomMember(person.userId, person.name, owner = person.userId == owner, online = member.bool("online") == true)
            },
            invited = people(body, "invited").orEmpty(),
        )
    }

    /** The kind of a message, for a connection whose messages say nothing more. */
    fun type(text: String): String? = message(text)?.string("type")

    private fun message(text: String): Map<String, Any?>? = try {
        Json.parse(text).asObject()
    } catch (e: JsonFormatException) {
        null
    }

    fun event(text: String): RoomEvent? {
        val body = message(text) ?: return null
        return when (body.string("type")) {
            "hello" -> RoomEvent.Hello(
                you = body.string("you") ?: return null,
                serverTime = body.long("serverTime") ?: return null,
                room = body.obj("room")?.let(::room) ?: return null,
                messages = body.list("messages").orEmpty().mapNotNull { it.asObject()?.let(::message) },
            )
            "room" -> body.obj("room")?.let(::room)?.let(RoomEvent::Changed)
            "chat" -> message(body)?.let(RoomEvent::Chat)
            "reaction" -> RoomEvent.Reaction(
                userId = body.string("userId") ?: return null,
                emoji = body.string("emoji")?.takeIf { it in REACTIONS } ?: return null,
            )
            "channel" -> RoomEvent.ChannelChanged(
                channel = body.obj("channel")?.let(::channel) ?: return null,
                rev = body.long("rev") ?: return null,
                userId = body.string("userId") ?: return null,
            )
            "error" -> RoomEvent.Refused(body.string("code") ?: return null, body.string("clientMsgId"))
            else -> null
        }
    }

    private fun message(body: Map<String, Any?>): ChatMessage? = ChatMessage(
        id = body.string("id") ?: return null,
        userId = body.string("userId") ?: return null,
        text = body.string("text") ?: return null,
        at = body.long("at") ?: return null,
        clientMsgId = body.string("clientMsgId") ?: return null,
    )

    private fun channel(body: Map<String, Any?>): RoomChannel? = body.string("name")?.let { RoomChannel(it, body.string("tvgId")) }

    private fun person(body: Map<String, Any?>): Person? =
        Person(body.string("userId") ?: return null, body.string("name") ?: return null)

    private fun people(body: Map<String, Any?>, name: String): List<Person>? =
        body.list(name)?.mapNotNull { it.asObject()?.let(::person) }
}
