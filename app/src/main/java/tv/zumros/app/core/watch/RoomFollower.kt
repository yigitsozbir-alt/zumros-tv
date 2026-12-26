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
    /** It plays the room's channel, or the room has none yet. */
    TOGETHER,

    /** The viewer's new channel becomes the room's in a moment, unless Back is pressed. */
    MOVING,

    /** It plays something else, on purpose. */
    APART,

    /**
     * It is not on the room's channel, and nobody meant that: its own shows no picture, the app
     * chose another, or the list is still loading. It follows and leads as one [TOGETHER] does,
     * and offers the way back as one [APART] does.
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
    data class WatchingApart(val channel: RoomChannel) : RoomMove
}

/**
 * Keeps this device and its room on the same channel (`docs/design.md`, Watch Party). The room's
 * new channel plays here at once. A channel the viewer changes to becomes the room's three
 * seconds after its first picture, for whoever may choose; Back in that time keeps it to this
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
    val place: StateFlow<RoomPlace> = _place.asStateFlow()

    private var room: Room? = null
    private var you: String? = null
    private var count: Job? = null

    /** The change this device asked for and has not seen confirmed. */
    private var asked: RoomChannel? = null

    /** The room's channel could not be looked for yet. */
    private var waitsForList = false

    /** The viewer has just joined or opened [room]: this device goes to its channel, or gives it one. */
    fun enter(room: Room, you: String?) {
        leave()
        this.room = room
        this.you = you
        val channel = room.channel
        if (channel != null) follow(channel) else offer(room)
    }

    /** The viewer has opened a room that was there already: what plays here does not change by itself. */
    fun resume(room: Room, you: String?) {
        leave()
        this.room = room
        this.you = you
        val channel = room.channel
        when {
            channel == null -> offer(room)
            !tuner.isPlaying(channel) -> _place.value = RoomPlace.APART
        }
    }

    fun leave() {
        room = null
        settle(RoomPlace.TOGETHER)
    }

    /** The room as the server says it is now. */
    fun onRoom(next: Room) {
        val before = room ?: return
        room = next
        if (next.rev == before.rev) {
            if (_place.value == RoomPlace.MOVING && !next.mayChoose(you)) apart()
            return
        }
        val channel = next.channel ?: return
        if (asked != null && next.channelBy == you) {
            // This device's own change, confirmed. The viewer may have moved on meanwhile.
            asked = null
            if (_place.value == RoomPlace.TOGETHER) settle(RoomPlace.TOGETHER)
            return
        }
        when {
            tuner.isPlaying(channel) -> settle(RoomPlace.TOGETHER)
            asked != null || _place.value == RoomPlace.MOVING -> {
                settle(RoomPlace.APART)
                onMove(RoomMove.Overtaken(channel))
            }
            _place.value == RoomPlace.APART -> Unit
            else -> {
                follow(channel)
                if (_place.value == RoomPlace.TOGETHER) onMove(RoomMove.ChangedBy(next.channelBy, channel))
            }
        }
    }

    /** A channel shows its first picture here; [byViewer] when the viewer chose it. */
    fun onPlaying(channel: RoomChannel, byViewer: Boolean) {
        val room = room ?: return
        if (room.channel?.let(tuner::isPlaying) == true) return settle(RoomPlace.TOGETHER)
        if (!byViewer) return drift()
        if (_place.value == RoomPlace.APART || _place.value == RoomPlace.MISSING) return
        if (!room.mayChoose(you)) return apart()
        // An earlier change may still wait for the room's answer: it stays asked for.
        count?.cancel()
        _place.value = RoomPlace.MOVING
        count = scope.launch {
            delay(settleMs)
            count = null
            // The viewer may have gone on: the next channel counts for itself once it shows a picture.
            if (tuner.isPlaying(channel)) ask(channel) else _place.value = RoomPlace.TOGETHER
        }
    }

    /** The player has given up on the channel it was on. */
    fun onGaveUp() = drift()

    /** The viewer's list has loaded or changed: a channel it lacked may be there now. */
    fun onListChanged() {
        val channel = room?.channel ?: return
        when {
            waitsForList -> follow(channel)
            _place.value == RoomPlace.MISSING && tuner.has(channel) -> _place.value = RoomPlace.APART
        }
    }

    /** Back: the new channel stays on this device alone. False when there was nothing to stop. */
    fun back(): Boolean {
        if (_place.value != RoomPlace.MOVING) return false
        apart()
        return true
    }

    fun returnToRoom() {
        val channel = room?.channel
        if (channel == null) settle(RoomPlace.TOGETHER) else follow(channel)
    }

    private fun follow(channel: RoomChannel) {
        when {
            tuner.isPlaying(channel) || tuner.tune(channel) -> settle(RoomPlace.TOGETHER)
            !tuner.listed -> {
                settle(RoomPlace.ADRIFT)
                waitsForList = true
            }
            else -> {
                settle(RoomPlace.MISSING)
                onMove(RoomMove.NotHere(channel))
            }
        }
    }

    /** A room without a channel gets the one playing here, from whoever may choose. */
    private fun offer(room: Room) {
        val here = tuner.playing ?: return
        if (room.mayChoose(you)) ask(here)
    }

    private fun drift() {
        val channel = room?.channel ?: return
        if (_place.value == RoomPlace.TOGETHER && asked == null && !tuner.isPlaying(channel)) _place.value = RoomPlace.ADRIFT
    }

    private fun ask(channel: RoomChannel) {
        val room = room ?: return
        if (!choose(channel, room.rev)) return apart()
        settle(RoomPlace.TOGETHER)
        asked = channel
        // A room that took no change (too many of them, or the connection went) keeps its channel.
        count = scope.launch {
            delay(ANSWER_MS)
            count = null
            apart()
        }
    }

    private fun apart() {
        // A room without a channel is nothing to be apart from: the next one may be its first.
        val channel = room?.channel ?: return settle(RoomPlace.TOGETHER)
        settle(RoomPlace.APART)
        onMove(RoomMove.WatchingApart(channel))
    }

    private fun settle(place: RoomPlace) {
        count?.cancel()
        count = null
        asked = null
        waitsForList = false
        _place.value = place
    }

    companion object {
        const val SETTLE_MS = 3_000L
        private const val ANSWER_MS = 6_000L
    }
}
