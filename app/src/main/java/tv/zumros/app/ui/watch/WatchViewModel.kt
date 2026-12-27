package tv.zumros.app.ui.watch

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tv.zumros.app.core.remote.ApiError
import tv.zumros.app.core.remote.ApiResult
import tv.zumros.app.core.speech.Dictation
import tv.zumros.app.core.speech.SpokenMessage
import tv.zumros.app.core.speech.SpokenPhase
import tv.zumros.app.core.watch.InboxLive
import tv.zumros.app.core.watch.LineState
import tv.zumros.app.core.watch.LiveStatus
import tv.zumros.app.core.watch.MyFriends
import tv.zumros.app.core.watch.MyRooms
import tv.zumros.app.core.watch.Person
import tv.zumros.app.core.watch.Room
import tv.zumros.app.core.watch.RoomChannel
import tv.zumros.app.core.watch.RoomEnding
import tv.zumros.app.core.watch.RoomFollower
import tv.zumros.app.core.watch.RoomInvite
import tv.zumros.app.core.watch.RoomLive
import tv.zumros.app.core.watch.RoomLiveState
import tv.zumros.app.core.watch.RoomMove
import tv.zumros.app.core.watch.RoomPlace
import tv.zumros.app.core.watch.WatchService
import java.util.UUID

/**
 * Watch Party on this device: the room it is in, what waits for an answer, and what of it is on
 * screen. It touches the player only through [RoomPlayer], and nothing of it is stored: a room
 * lives on the server, and leaving the app is not leaving the room.
 */
class WatchViewModel(
    private val service: WatchService,
    private val player: RoomPlayer,
    private val dictation: Dictation,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : ViewModel(), WatchActions, RoomPlayer.Listener {

    private val _uiState = MutableStateFlow(WatchUiState())
    val uiState: StateFlow<WatchUiState> = _uiState.asStateFlow()

    private val follower = RoomFollower(
        scope = viewModelScope,
        tuner = player,
        choose = { channel, ifRev -> live?.choose(channel, ifRev) == true },
        onMove = ::onMove,
    )
    private val spoken = SpokenMessage(viewModelScope, dictation, player::quiet)

    /** When the speaking page last changed its rows by itself. */
    private var rowsAt = 0L

    private val _microphoneAsked = Channel<Unit>(Channel.BUFFERED)

    /** Android has to ask the viewer for the microphone; [onMicrophone] takes the answer. */
    val microphoneAsked = _microphoneAsked.receiveAsFlow()

    private var live: RoomLive? = null
    private var liveJob: Job? = null

    /** True until the first greeting of a room this device has just joined or opened. */
    private var entering = false
    private var greeted = false
    private val known = HashSet<String>()

    /** The viewer has asked to leave the room: its end is no news then. */
    private var leaving = false

    private var started = false
    private var signedIn = false

    private val inbox = InboxLive(service, viewModelScope, onNews = { load(news = true) })

    /** Word of something new came while the server was answering: it is asked once more. */
    private var newer = false

    /** Nothing of the app's own lies over the picture, where a notice would be lost. */
    private var noticesShown = true

    /** A mandatory update stands in front of the app. */
    private var held = false

    /** Invitations and requests the viewer has been told of, or has had in sight. */
    private val told = HashSet<String>()
    private var toldOfRoom: String? = null
    private var loadJob: Job? = null
    private var loadedAt = 0L
    private var codeExpiresAt: Long? = null
    private var noticeJob: Job? = null
    private var heldBackJob: Job? = null

    init {
        player.listener = this
        viewModelScope.launch {
            follower.place.collect { place ->
                val counted = _uiState.value.place == RoomPlace.MOVING && place != RoomPlace.MOVING
                _uiState.update { it.copy(place = place) }
                if (place == RoomPlace.MOVING) tell(WatchNotice.RoomFollows, RoomFollower.SETTLE_MS)
                else if (_uiState.value.notice == WatchNotice.RoomFollows) hush()
                if (counted && _uiState.value.inRoom) holdBack()
            }
        }
        viewModelScope.launch {
            spoken.state.collect { now ->
                if (!now.phase.open || !_uiState.value.spoken.phase.open) rowsAt = clock()
                _uiState.update { it.copy(spoken = now) }
            }
        }
        // Whatever closes the page, the microphone closes with it.
        viewModelScope.launch {
            _uiState.map { it.page is WatchPage.Speaking }.distinctUntilChanged().collect { open -> if (!open) spoken.stop() }
        }
    }

    fun onStart() {
        started = true
        live?.start()
        if (signedIn) lookOut()
    }

    private fun lookOut() {
        load()
        inbox.start()
    }

    /** Off screen there is no connection; the seat stays taken until the room closes. */
    fun onStop() {
        started = false
        live?.stop()
        inbox.stop()
        // Nothing listens off screen. A message already heard waits to be read, as a typed one does,
        // and the page waits for the answer when Android's question for the microphone covers the app.
        val page = _uiState.value.page
        if (page is WatchPage.Speaking && spoken.state.value.phase.open) open(page.before)
    }

    fun onOnline() {
        live?.wake()
        inbox.wake()
    }

    /** The app has an account now, or no longer has one. */
    fun onAccount(present: Boolean) {
        if (signedIn == present) return
        signedIn = present
        if (present) {
            if (started) lookOut()
        } else {
            inbox.stop()
            leaveHere()
            loadJob?.cancel()
            told.clear()
            toldOfRoom = null
            hush()
            _uiState.value = WatchUiState()
        }
    }

    override fun onCleared() {
        player.listener = null
        live?.stop()
        inbox.stop()
    }

    // --- What the server knows ---

    override fun onReload() = load()

    /**
     * Where the server cannot say that something is new, an invitation is looked for when the viewer
     * does something that may well want one, a new channel or the channel panel, and never on a timer.
     */
    private fun loadIfDue() {
        if (started && signedIn && clock() - loadedAt >= LOAD_INTERVAL_MS) load()
    }

    private fun load(news: Boolean = false) {
        if (loadJob?.isActive == true) {
            newer = newer || news
            return
        }
        loadedAt = clock()
        loadJob = viewModelScope.launch {
            do {
                newer = false
                look()
            } while (newer && signedIn)
        }
    }

    private suspend fun look() {
        val (rooms, friends) = coroutineScope {
            val rooms = async { service.rooms() }
            val friends = async { service.friends() }
            rooms.await() to friends.await()
        }
        if (!signedIn) return
        val error = (rooms as? ApiResult.Failed)?.error ?: (friends as? ApiResult.Failed)?.error
        when {
            error == ApiError.Unauthorized -> player.onSessionEnded()
            // A server from before Watch Party: the app stays as it was.
            error == ApiError.NotFound || error == ApiError.Forbidden -> _uiState.update { it.copy(available = false, page = null) }
            error != null -> _uiState.update { it.copy(available = true, error = reasonOf(error)) }
            rooms is ApiResult.Ok && friends is ApiResult.Ok -> show(rooms.value, friends.value)
        }
    }

    private fun show(rooms: MyRooms, friends: MyFriends) {
        val inRoom = _uiState.value.inRoom
        if (inRoom && rooms.room?.id != live?.roomId) {
            // Closed or left from another device while this one was away, or left here just now.
            endedHere(WatchNotice.Closed.takeUnless { leaving })
        }
        _uiState.update {
            it.copy(
                available = true,
                loaded = true,
                error = null,
                // Who is still asked is known from here only: the room itself never says it.
                room = if (it.inRoom) it.room?.copy(invited = rooms.room?.invited.orEmpty()) else rooms.room,
                invites = rooms.invites,
                friends = friends.friends,
                requests = friends.incoming,
                // It has ended, or the account has made another one elsewhere.
                friendCode = it.friendCode.takeIf { friends.codeExpiresAt == codeExpiresAt },
            )
        }
        if (_uiState.value.inRoom) rooms.room?.let { live?.setRoom(it) }
        if (_uiState.value.page == WatchPage.MyCode && _uiState.value.friendCode == null) onNewCode()
        if (rooms.room == null) toldOfRoom = null
        // One that is over may be made again, and is news then.
        told.retainAll(rooms.invites.map { it.key } + friends.incoming.map { it.key })
        tellNews()
    }

    /**
     * Over the picture, once each and one at a time: what came while the viewer was not looking.
     * While the picture is covered it waits, and Watch Party's first page has it all in sight.
     */
    private fun tellNews() {
        val state = _uiState.value
        if (state.page == WatchPage.Home) {
            state.invites.mapTo(told) { it.key }
            state.requests.mapTo(told) { it.key }
            toldOfRoom = state.room?.id
        }
        if (!noticesShown || held || state.page != null || state.inRoom || state.notice != null) return
        val invite = state.invites.firstOrNull { it.key !in told }
        val room = state.room?.takeIf { it.id != toldOfRoom }
        val request = state.requests.firstOrNull { it.key !in told }
        when {
            invite != null -> {
                told += invite.key
                tell(WatchNotice.Invited(invite.from.name), LONG_NOTICE_MS)
            }
            room != null -> {
                toldOfRoom = room.id
                tell(WatchNotice.StillOpen(room.name), LONG_NOTICE_MS)
            }
            request != null -> {
                told += request.key
                tell(WatchNotice.WantsToBeFriends(request.name), LONG_NOTICE_MS)
            }
        }
    }

    private val RoomInvite.key get() = "room:$roomId"
    private val Person.key get() = "friend:$userId"

    // --- Pages ---

    override fun onOpenWatch() {
        if (!_uiState.value.available) return
        hush()
        if (_uiState.value.inRoom) {
            open(WatchPage.Room)
        } else {
            open(WatchPage.Home)
            load()
        }
    }

    override fun onOpenPage(page: WatchPage) {
        open(page)
        if (page == WatchPage.MyCode && _uiState.value.friendCode == null) onNewCode()
        // Who has answered an invitation, and who is a friend by now.
        if (page == WatchPage.People) load()
    }

    private fun open(page: WatchPage?) {
        _uiState.update {
            it.copy(
                page = page,
                error = null,
                unread = if (page is WatchPage.InRoom) 0 else it.unread,
                draft = if (page is WatchPage.Typing) page.text else it.draft,
            )
        }
        tellNews()
    }

    override fun onWatchBack() {
        val page = _uiState.value.page
        when (page) {
            null -> follower.back()
            WatchPage.Home, WatchPage.Room -> open(null)
            is WatchPage.InRoom -> open(
                when {
                    !_uiState.value.inRoom -> null
                    page is WatchPage.Typing -> WatchPage.Phrases
                    page is WatchPage.Speaking -> page.before
                    else -> WatchPage.Room
                },
            )
            else -> {
                open(WatchPage.Home)
                load()
            }
        }
    }

    /** The screen has just said that Back keeps the channel here: a press a moment late must not leave the app. */
    private fun holdBack() {
        heldBackJob?.cancel()
        _uiState.update { it.copy(backHeld = true) }
        heldBackJob = viewModelScope.launch {
            delay(BACK_HELD_MS)
            _uiState.update { it.copy(backHeld = false) }
        }
    }

    override fun onCovered() {
        if (_uiState.value.page != null) open(null)
        loadIfDue()
    }

    override fun onNoticesShown(shown: Boolean) {
        noticesShown = shown
        tellNews()
    }

    // --- Rooms ---

    override fun onEnterRoom() {
        val room = _uiState.value.room ?: return
        if (_uiState.value.inRoom) open(WatchPage.Room) else enter(room, fresh = false)
    }

    override fun onJoin(invite: RoomInvite) = ask({ service.join(invite.roomId) }) { room ->
        forget(invite)
        enter(room, fresh = true)
    }

    override fun onDecline(invite: RoomInvite) = ask({ service.declineInvite(invite.roomId) }) {
        forget(invite)
        open(WatchPage.Home)
    }

    /** It has been answered; made again, it is a new one. */
    private fun forget(invite: RoomInvite) {
        told -= invite.key
        _uiState.update { state -> state.copy(invites = state.invites.filterNot { it.roomId == invite.roomId }) }
    }

    override fun onCreateRoom(name: String) {
        val everyone = (_uiState.value.page as? WatchPage.NewRoom)?.everyoneChooses ?: true
        ask({ service.createRoom(name, everyone) }) { room ->
            // Whoever makes a room owns it; the greeting that says so is still to come.
            _uiState.update { it.copy(you = room.ownerId) }
            enter(room, fresh = true)
            // An empty room needs company first.
            if (_uiState.value.friends.isNotEmpty()) open(WatchPage.People)
        }
    }

    override fun onInvite(friend: Person) {
        val room = _uiState.value.room ?: return
        ask({ service.invite(room.id, friend.userId) }) { answer ->
            _uiState.update { it.copy(room = it.room?.copy(invited = answer.invited)) }
        }
    }

    override fun onLeaveRoom() {
        val state = _uiState.value
        val room = state.room ?: return
        leaving = true
        ask({ if (state.isOwner) service.close(room.id) else service.leave(room.id) }) {
            leaveHere()
            _uiState.update { it.copy(page = it.page.takeUnless { page -> page is WatchPage.InRoom }, room = null) }
            tellNews()
        }
    }

    private fun enter(room: Room, fresh: Boolean) {
        leaveHere()
        hush()
        entering = fresh
        greeted = false
        known.clear()
        toldOfRoom = room.id
        val connection = RoomLive(room.id, service, viewModelScope, clock, newId)
        connection.setRoom(room)
        live = connection
        _uiState.update {
            it.copy(
                inRoom = true,
                page = WatchPage.Room,
                room = room,
                error = null,
                unread = 0,
                lines = emptyList(),
                status = LiveStatus.CONNECTING,
                canSpeak = dictation.available,
            )
        }
        liveJob = viewModelScope.launch { connection.state.collect(::onLive) }
        if (started) connection.start()
    }

    /** This device is no longer in a room; the picture goes on as it is. */
    private fun leaveHere() {
        liveJob?.cancel()
        liveJob = null
        live?.stop()
        live = null
        follower.leave()
        _uiState.update {
            it.copy(inRoom = false, lines = emptyList(), reactions = emptyList(), slow = false, unread = 0, draft = "")
        }
    }

    private fun onLive(state: RoomLiveState) {
        if (state.status == LiveStatus.ENDED) return onRoomEnded(state.ending)
        val room = state.room ?: return
        val before = _uiState.value
        _uiState.update {
            it.copy(
                room = room.copy(invited = it.room?.invited.orEmpty().filter { p -> room.nameOf(p.userId) == null }),
                you = state.you ?: it.you,
                status = state.status,
                lines = state.lines,
                reactions = state.reactions,
                slow = state.slow,
            )
        }
        if (state.status != LiveStatus.OPEN) {
            if (greeted && before.status == LiveStatus.OPEN && before.page == null && started) tell(WatchNotice.ConnectionLost)
            return
        }
        val firstGreeting = !greeted
        greeted = true
        if (!firstGreeting) {
            follower.onRoom(room)
        } else if (entering) {
            entering = false
            follower.enter(room, state.you)
        } else {
            follower.resume(room, state.you)
        }
        val fresh = state.lines.filter { it.state == LineState.SENT && known.add(it.id) && it.userId != state.you }
        // What was said before this device came in is no news.
        if (firstGreeting || fresh.isEmpty() || _uiState.value.page is WatchPage.InRoom) return
        _uiState.update { it.copy(unread = it.unread + fresh.size) }
        fresh.last().let { tell(WatchNotice.Message(room.nameOf(it.userId), it.text)) }
    }

    private fun onRoomEnded(ending: RoomEnding?) {
        val notice = when (ending) {
            RoomEnding.SESSION -> {
                leaveHere()
                return player.onSessionEnded()
            }
            RoomEnding.CLOSED -> WatchNotice.Closed
            RoomEnding.EXPIRED -> WatchNotice.Expired
            RoomEnding.REMOVED -> WatchNotice.Removed
            // The same sign-in opened the room again; this connection gives way to it.
            RoomEnding.REPLACED, null -> null
        }
        endedHere(notice.takeUnless { leaving })
    }

    private fun endedHere(notice: WatchNotice?) {
        leaveHere()
        _uiState.update {
            it.copy(
                room = if (notice == null) it.room else null,
                page = it.page.takeUnless { page -> page is WatchPage.InRoom },
            )
        }
        if (notice != null) tell(notice, LONG_NOTICE_MS) else tellNews()
    }

    // --- The channel ---

    override fun onLeaving() = follower.onLeaving()

    override fun onTuned(byViewer: Boolean) = follower.onTuned(byViewer)

    override fun onPlaying(channel: RoomChannel, byViewer: Boolean) {
        follower.onPlaying(channel, byViewer)
        if (!_uiState.value.inRoom) loadIfDue()
    }

    override fun onGaveUp() = follower.onGaveUp()

    override fun onHeld(held: Boolean) {
        this.held = held
        if (held) onCovered() else tellNews()
    }

    override fun onListChanged() = follower.onListChanged()

    override fun onReturnToRoom() {
        follower.returnToRoom()
        if (_uiState.value.place == RoomPlace.TOGETHER) hush()
    }

    private fun onMove(move: RoomMove) = tell(
        when (move) {
            is RoomMove.ChangedBy -> WatchNotice.ChangedBy(_uiState.value.room?.nameOf(move.userId), move.channel.name)
            is RoomMove.NotHere -> WatchNotice.NotInList(move.channel.name)
            is RoomMove.Overtaken -> WatchNotice.Overtaken(move.channel.name)
            is RoomMove.NotTaken -> WatchNotice.NotTaken(move.channel.name)
            is RoomMove.WatchingApart -> WatchNotice.Apart(move.channel.name)
        },
    )

    // --- Talking ---

    override fun onSay(text: String) {
        val said = text.trim()
        if (said.isEmpty()) return
        val page = _uiState.value.page
        if (justCameUp) return
        live?.say(said)
        open(WatchPage.Room)
        if (page is WatchPage.Typing || page is WatchPage.Speaking && page.from != null) _uiState.update { it.copy(draft = "") }
    }

    override fun onSpeak() {
        val state = _uiState.value
        if (!state.inRoom || !state.canSpeak || justCameUp) return
        val page = state.page as? WatchPage.Speaking ?: WatchPage.Speaking(state.page as? WatchPage.Typing)
        if (state.page != page) open(page)
        if (dictation.allowed) {
            spoken.start(page.typed)
        } else {
            spoken.ask(page.typed)
            _microphoneAsked.trySend(Unit)
        }
    }

    /** The viewer's answer to Android's question. */
    fun onMicrophone(allowed: Boolean) {
        val page = _uiState.value.page as? WatchPage.Speaking ?: return
        if (allowed) spoken.start(page.typed) else spoken.refuse()
    }

    override fun onSpoken() {
        if (!justCameUp) spoken.finish()
    }

    /** The speech service comes to its end while the viewer's thumb is on OK: that press was for the row before. */
    private val justCameUp: Boolean
        get() = _uiState.value.page is WatchPage.Speaking && clock() - rowsAt in 0 until UNREAD_MS

    private val WatchPage.Speaking.typed: String get() = from?.text.orEmpty()
    private val WatchPage.Speaking.before: WatchPage get() = from ?: WatchPage.Room

    override fun onReact(emoji: String) {
        _uiState.update { it.copy(lastReaction = emoji) }
        live?.react(emoji)
    }

    // --- Friends ---

    override fun onAnswerRequest(from: Person, accept: Boolean) = ask({ service.answerFriend(from.userId, accept) }) {
        told -= from.key
        _uiState.update { state ->
            state.copy(
                requests = state.requests.filterNot { it.userId == from.userId },
                friends = if (accept) state.friends + from else state.friends,
            )
        }
        open(WatchPage.Home)
    }

    override fun onNewCode() = ask({ service.createFriendCode() }) { code ->
        codeExpiresAt = code.expiresAt
        _uiState.update { it.copy(friendCode = code.code) }
    }

    // --- Asking the server ---

    /** One question at a time; an answer that is no answer is said on the page that asked. */
    private fun <T> ask(question: suspend () -> ApiResult<T>, answered: (T) -> Unit) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val result = question()
            leaving = false
            _uiState.update { it.copy(busy = false) }
            if (!signedIn) return@launch
            when {
                result is ApiResult.Ok -> {
                    // What is being read now may be from before this change: it is read anew.
                    val reading = loadJob?.isActive == true
                    loadJob?.cancel()
                    answered(result.value)
                    if (reading) load()
                }
                result is ApiResult.Failed && result.error == ApiError.Unauthorized -> player.onSessionEnded()
                result is ApiResult.Failed -> _uiState.update { it.copy(error = reasonOf(result.error)) }
            }
        }
    }

    private fun reasonOf(error: ApiError): WatchError = when (error) {
        ApiError.Network, ApiError.NoServer -> WatchError.OFFLINE
        ApiError.NotFound -> WatchError.INVITE_GONE
        is ApiError.RateLimited -> WatchError.TOO_MANY
        is ApiError.Rejected -> when (error.code) {
            "already_in_room" -> WatchError.ALREADY_IN_ROOM
            "room_full" -> WatchError.ROOM_FULL
            "room_closed" -> WatchError.INVITE_GONE
            else -> WatchError.FAILED
        }
        else -> WatchError.FAILED
    }

    // --- Notices ---

    private fun tell(notice: WatchNotice, forMs: Long = NOTICE_MS) {
        noticeJob?.cancel()
        _uiState.update { it.copy(notice = notice) }
        noticeJob = viewModelScope.launch {
            delay(forMs)
            _uiState.update { it.copy(notice = null) }
            tellNews()
        }
    }

    private fun hush() {
        noticeJob?.cancel()
        noticeJob = null
        _uiState.update { it.copy(notice = null) }
    }

    private companion object {
        const val NOTICE_MS = 5_000L

        /** What came while nobody was looking, and the end of a room, stay a little longer. */
        const val LONG_NOTICE_MS = 8_000L
        const val LOAD_INTERVAL_MS = 60_000L
        const val BACK_HELD_MS = 2_000L

        /** Nobody has read a message this soon after it appeared. */
        const val UNREAD_MS = 700L
    }
}
