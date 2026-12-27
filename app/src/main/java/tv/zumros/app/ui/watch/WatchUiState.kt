package tv.zumros.app.ui.watch

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import tv.zumros.app.core.speech.Spoken
import tv.zumros.app.core.watch.ChatLine
import tv.zumros.app.core.watch.LiveStatus
import tv.zumros.app.core.watch.Person
import tv.zumros.app.core.watch.REACTIONS
import tv.zumros.app.core.watch.Room
import tv.zumros.app.core.watch.RoomInvite
import tv.zumros.app.core.watch.RoomPlace
import tv.zumros.app.core.watch.ShownReaction

/** What of Watch Party is on the screen. Back goes from the later ones to Home or to the room. */
sealed interface WatchPage {
    data object Home : WatchPage
    data class Invitation(val invite: RoomInvite) : WatchPage
    data class FriendRequest(val from: Person) : WatchPage
    data class NewRoom(val everyoneChooses: Boolean = true) : WatchPage
    data object MyCode : WatchPage

    /** The panel at the right of the picture, and what opens inside it. */
    sealed interface InRoom : WatchPage
    data object Room : InRoom
    data object Phrases : InRoom
    data class Typing(val text: String = "") : InRoom

    /** The viewer speaks into the remote; [from] is the keyboard it goes on from, if any. */
    data class Speaking(val from: Typing? = null) : InRoom
    data object People : InRoom
    data object Leaving : InRoom
}

/** Said over the picture for a few seconds, without taking focus. */
sealed interface WatchNotice {
    /** Counted down: Back keeps the new channel to this device. */
    data object RoomFollows : WatchNotice
    data class ChangedBy(val name: String?, val channel: String) : WatchNotice
    data class NotInList(val channel: String) : WatchNotice
    data class Apart(val channel: String) : WatchNotice
    data class Overtaken(val channel: String) : WatchNotice
    data class NotTaken(val channel: String) : WatchNotice
    data class Message(val name: String?, val text: String) : WatchNotice
    data object ConnectionLost : WatchNotice
    data class Invited(val name: String) : WatchNotice
    data class WantsToBeFriends(val name: String) : WatchNotice

    /** This account's room is open, from before the app started or on another device. */
    data class StillOpen(val room: String) : WatchNotice

    /** The room is over for this device; the app is itself again. */
    data object Removed : WatchNotice
    data object Closed : WatchNotice
    data object Expired : WatchNotice
}

/** Why the last thing asked for did not happen. */
enum class WatchError { OFFLINE, INVITE_GONE, ALREADY_IN_ROOM, ROOM_FULL, TOO_MANY, FAILED }

@Immutable
data class WatchUiState(
    /** False without an account, and on a server that has no rooms yet: nothing of it shows. */
    val available: Boolean = false,
    val page: WatchPage? = null,
    /** False until the server has answered once; what was known before stays on screen meanwhile. */
    val loaded: Boolean = false,
    /** An answer is awaited; a second press does nothing. */
    val busy: Boolean = false,
    val error: WatchError? = null,
    /** This account's own id. */
    val you: String? = null,
    /** The open room this account sits in, on whatever device. */
    val room: Room? = null,
    val invites: List<RoomInvite> = emptyList(),
    val friends: List<Person> = emptyList(),
    val requests: List<Person> = emptyList(),
    val friendCode: String? = null,

    /** This device is in the room: the player wears Watch Party's colours and follows its channel. */
    val inRoom: Boolean = false,
    val status: LiveStatus = LiveStatus.CONNECTING,
    val place: RoomPlace = RoomPlace.TOGETHER,
    val lines: List<ChatLine> = emptyList(),
    val reactions: List<ShownReaction> = emptyList(),
    /** Reactions are held back for a moment. */
    val slow: Boolean = false,
    val unread: Int = 0,
    /** Typed and not sent yet; it waits while another page of the room is open. */
    val draft: String = "",
    /** The device has a speech service: a message can be said instead of typed. */
    val canSpeak: Boolean = false,
    val spoken: Spoken = Spoken(),
    val lastReaction: String = REACTIONS.first(),
    val notice: WatchNotice? = null,
    /** The countdown on which Back kept a channel to this device has just ended; a late press does nothing. */
    val backHeld: Boolean = false,
) {
    /** Answers this account owes: shown beside the seat icon. */
    val waiting: Int get() = invites.size + requests.size

    /** Back does something here before it reaches the player. */
    val canGoBack: Boolean get() = page != null || place == RoomPlace.OPENING || place == RoomPlace.MOVING || backHeld

    val isOwner: Boolean get() = room != null && room.ownerId == you

    /** What the keys go on with after speaking: after a try that brought nothing, what was typed before it. */
    val forKeyboard: String get() = spoken.text.ifEmpty { draft }
}

@Stable
interface WatchActions {
    /** The seat icon, or Right twice: the room when this device is in one, else Home. */
    fun onOpenWatch()
    fun onOpenPage(page: WatchPage)
    fun onWatchBack()

    /** Another screen of the app has opened over Watch Party. */
    fun onCovered()

    /** Whether a notice over the picture can be seen now, or something of the app's lies over it. */
    fun onNoticesShown(shown: Boolean)
    fun onReload()
    fun onEnterRoom()
    fun onJoin(invite: RoomInvite)
    fun onDecline(invite: RoomInvite)
    fun onCreateRoom(name: String)
    fun onInvite(friend: Person)
    fun onLeaveRoom()
    fun onReturnToRoom()
    fun onSay(text: String)

    /** Listens to a message, or to it once more. */
    fun onSpeak()

    /** The viewer has finished speaking. */
    fun onSpoken()
    fun onReact(emoji: String)
    fun onAnswerRequest(from: Person, accept: Boolean)
    fun onNewCode()
}
