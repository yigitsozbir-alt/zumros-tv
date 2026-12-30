package tv.zumros.app.core.watch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What a room needs of the player's side. It never learns an address: only [RoomChannel]s pass. */
interface RoomTuner {
    /** False until the viewer's channel list has loaded: what it lacks may still come. */
    val listed: Boolean

    /** The channel playing here as a room may know it; null when nothing plays. */
    val playing: RoomChannel?

    /** Whether the viewer's own list has [channel]. */
    fun has(channel: RoomChannel): Boolean

    fun isPlaying(channel: RoomChannel): Boolean

    /** Plays [channel] from the viewer's own list; false when it is not there. */
    fun tune(channel: RoomChannel): Boolean
}

/** Where this device stands beside its room's channel. */
enum class RoomPlace {
    /** It is on the room's channel, or the room has none yet. */
    TOGETHER,

    /** The viewer's new channel shows no picture yet. */
    OPENING,

    /** The viewer's new channel becomes the room's in a moment, unless Back is pressed. */
    MOVING,

    /** It plays something else, on purpose. */
    APART,

    /**
     * It is not on the room's channel, and nobody meant that: its own shows no picture, the app
     * chose another, the room did not take it, or the list is still loading. It follows and leads
     * as one [TOGETHER] does, and offers the way back as one [APART] does.
     */
    ADRIFT,

    /** The room's channel is not in this device's list. What played goes on playing. */
    MISSING,
}

/** What just happened to the channel, to be told once. */
sealed interface RoomMove {
    data class ChangedBy(val userId: String?, val channel: RoomChannel) : RoomMove
    data class NotHere(val channel: RoomChannel) : RoomMove

    /** Someone else changed the room's channel while this viewer was changing it. */
    data class Overtaken(val channel: RoomChannel) : RoomMove

    /** The viewer's change did not reach the room, which stays on [channel]. */
    data class NotTaken(val channel: RoomChannel) : RoomMove
    data class WatchingApart(val channel: RoomChannel) : RoomMove
}

/**
 * Keeps this device and its room on the same channel (`docs/design.md`, Watch Party). The room's
 * new channel plays here at once. A channel the viewer changes to becomes the room's three
 * seconds after its first picture, for whoever may choose; Back until then keeps it to this
 * device. A device that watches apart is never pulled back: only the viewer returns.
 */
class RoomFollower(
    private val scope: CoroutineScope,
    private val tuner: RoomTuner,
    private val choose: (channel: RoomChannel, ifRev: Long) -> Boolean,
    private val onMove: (RoomMove) -> Unit = {},
    private val settleMs: Long = SETTLE_MS,
) {
    private val _place = MutableStateFlow(RoomPlace.TOGETHER)

    /** Read off the facts below after every event ([look]); nothing sets it by hand. */
    val place: StateFlow<RoomPlace> = _place.asStateFlow()

    private var room: Room? = null
    private var you: String? = null

    /** The viewer keeps to a channel of their own until they return. */
    private var apart = false

    /** The channel the viewer has chosen shows no picture yet. */
    private var opening = false

    /** Runs from that picture until the channel is given to the room. */
    private var count: Job? = null

    /** The viewer's change the room has not answered yet; [answer] ends the wait for it. */
    private var asked: RoomChannel? = null
    private var answer: Job? = null

    /** The room's revision if it takes this device's last change. Its yes may come late, and takes nobody back. */
    private var askedRev = 0L

    /** The room's channel could not be looked for yet. */
    private var waitsForList = false

    /** What the room is on, or will be on once it has taken this viewer's change. */
    private val target: RoomChannel? get() = asked ?: room?.channel

    /** The viewer has just joined or opened [room]: this device goes to its channel, or gives it one. */
    fun enter(room: Room, you: String?) {
        begin(room, you)
        val channel = room.channel
        if (channel != null) follow(channel) else offer()
    }

    /** The viewer has opened a room that was there already: what plays here does not change by itself. */
    fun resume(room: Room, you: String?) {
        begin(room, you)
        val channel = room.channel ?: return offer()
        apart = !tuner.isPlaying(channel)
        look()
    }

    fun leave() {
        begin(null, null)
        look()
    }

    /** The room as the server says it is now. */
    fun onRoom(next: Room) {
        val before = room ?: return
        room = next
        if (next.rev == before.rev) {
            if (count != null && !next.mayChoose(you)) keepHere()
            return
        }
        val channel = next.channel ?: return
        when {
            // This device's own change, confirmed. The viewer may have moved on meanwhile.
            next.channelBy == you && next.rev == askedRev -> {
                stopWaiting()
                look()
            }
            tuner.isPlaying(channel) -> {
                clear()
                look()
            }
            apart -> {
                stopWaiting()
                look()
            }
            count != null || asked != null || _place.value == RoomPlace.OPENING -> {
                clear()
                apart = true
                look()
                onMove(RoomMove.Overtaken(channel))
            }
            else -> {
                follow(channel)
                if (_place.value == RoomPlace.TOGETHER) onMove(RoomMove.ChangedBy(next.channelBy, channel))
            }
        }
    }

    /** The viewer presses on to another channel: the one before is over, whatever comes. */
    fun onLeaving() {
        if (count == null) return
        stopCount()
        opening = true
        look()
    }

    /** Another channel is tuned here, its picture still to come, or none is; [byViewer] when the viewer chose it. */
    fun onTuned(byViewer: Boolean) {
        if (room == null) return
        stopCount()
        opening = byViewer
        look()
    }

    /** A channel shows its first picture here; [byViewer] when the viewer chose it. */
    fun onPlaying(channel: RoomChannel, byViewer: Boolean) {
        val room = room ?: return
        val target = target
        if (byViewer) opening = false
        when {
            target != null && tuner.isPlaying(target) -> {
                stopCount()
                apart = false
            }
            !byViewer -> if (target == null) return offer()
            apart || (target != null && isMissing(target)) -> Unit
            !room.mayChoose(you) -> return keepHere()
            else -> startCount(channel)
        }
        look()
    }

    /** The player has given up on the channel it was on: the room is not given it. */
    fun onGaveUp() = onTuned(byViewer = false)

    /** The viewer's list has loaded or changed: a channel it lacked may be there now. */
    fun onListChanged() {
        val channel = room?.channel ?: return
        if (waitsForList) follow(channel) else look()
    }

    /** Back: the new channel stays on this device alone. False when there was nothing to stop. */
    fun back(): Boolean {
        if (_place.value != RoomPlace.OPENING && _place.value != RoomPlace.MOVING) return false
        keepHere()
        return true
    }

    fun returnToRoom() {
        val channel = room?.channel
        if (channel != null) return follow(channel)
        clear()
        look()
    }

    private fun follow(channel: RoomChannel) {
        clear()
        val there = tuner.isPlaying(channel) || tuner.tune(channel)
        waitsForList = !there && !tuner.listed
        look()
        if (_place.value == RoomPlace.MISSING) onMove(RoomMove.NotHere(channel))
    }

    /**
     * A room without a channel gets the one playing here, from whoever may choose. That is not
     * the viewer's own change: if the room has got another meanwhile, this device goes there.
     */
    private fun offer() {
        val room = room
        val here = tuner.playing
        if (room != null && here != null && room.mayChoose(you) && choose(here, room.rev)) askedRev = room.rev + 1
        look()
    }

    private fun startCount(channel: RoomChannel) {
        stopCount()
        count = scope.launch {
            delay(settleMs)
            // Until an earlier change is answered, this one would be refused as out of date.
            answer?.join()
            count = null
            ask(channel)
        }
    }

    private fun ask(channel: RoomChannel) {
        val room = room ?: return
        if (!choose(channel, room.rev)) return notTaken()
        asked = channel
        askedRev = room.rev + 1
        answer = scope.launch {
            delay(ANSWER_MS)
            notTaken()
        }
        look()
    }

    /** The connection is away, there were too many changes, or the server refuses the channel's name. */
    private fun notTaken() {
        stopWaiting()
        look()
        val channel = room?.channel ?: return
        if (_place.value == RoomPlace.ADRIFT) onMove(RoomMove.NotTaken(channel))
    }

    /** What plays here is this viewer's own matter from now on. */
    private fun keepHere() {
        stopCount()
        opening = false
        val target = target
        apart = target != null
        look()
        if (target != null) onMove(RoomMove.WatchingApart(target))
    }

    private fun isMissing(channel: RoomChannel): Boolean = tuner.listed && !tuner.has(channel)

    private fun look() {
        val target = target
        // A room without a channel is nothing to be apart from: the next one may be its first.
        if (target == null) apart = false
        _place.value = when {
            count != null -> RoomPlace.MOVING
            target == null || tuner.isPlaying(target) -> RoomPlace.TOGETHER
            apart -> RoomPlace.APART
            isMissing(target) -> RoomPlace.MISSING
            opening -> RoomPlace.OPENING
            else -> RoomPlace.ADRIFT
        }
    }

    private fun begin(room: Room?, you: String?) {
        clear()
        this.room = room
        this.you = you
        askedRev = 0
    }

    private fun clear() {
        stopCount()
        stopWaiting()
        apart = false
        opening = false
        waitsForList = false
    }

    private fun stopCount() {
        count?.cancel()
        count = null
    }

    private fun stopWaiting() {
        answer?.cancel()
        answer = null
        asked = null
    }

    companion object {
        const val SETTLE_MS = 3_000L
        private const val ANSWER_MS = 6_000L
    }
}
