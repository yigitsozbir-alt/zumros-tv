package tv.zumros.app.core.update

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.io.File

/** What the latest release says about the installed app. */
internal sealed interface UpdateLookup {
    data class Available(val offer: UpdateOffer) : UpdateLookup

    /** No newer release, or none that passed the checks on its manifest: nothing to install. */
    data object UpToDate : UpdateLookup

    /** The release could not be read now: no network, or GitHub did not answer. */
    data object Unreachable : UpdateLookup
}

/** What the update flow needs from the device; on Android, `OtaUpdateManager`. */
internal interface UpdateDevice {
    suspend fun check(): UpdateLookup

    /** The offer's package, downloaded into the app's own update directory, or null. */
    suspend fun download(offer: UpdateOffer, onProgress: (DownloadProgress) -> Unit): File?

    /**
     * [file] as the package to hand to Android's installer, once it passed every check against
     * [offer] and the installed app, or null. A refused file is deleted.
     */
    suspend fun verify(offer: UpdateOffer, file: File): File?

    /** Deletes what the update directory holds, except [keep]. */
    suspend fun cleanUp(keep: File?)

    /** Whether Android lets this app hand a package to its installer. */
    fun canRequestInstalls(): Boolean
}

internal sealed interface UpdateState {
    /** No update stands between the viewer and the app. */
    data object Clear : UpdateState

    /** The app waits behind this update until Android has installed it. */
    sealed interface Blocking : UpdateState {
        val offer: UpdateOffer
    }

    /** A newer version is ready to be downloaded at the viewer's word. */
    data class Offered(override val offer: UpdateOffer) : Blocking

    data class Downloading(override val offer: UpdateOffer, val received: Long, val total: Long?) : Blocking {
        /** Whole percent, or null while the size is not known. */
        val percent: Int?
            get() = total?.takeIf { it > 0 }?.let { (received.coerceAtMost(it) * 100 / it).toInt() }
    }

    data class Verifying(override val offer: UpdateOffer) : Blocking

    /** TEKRAR DENE asks the release again before anything else is tried. */
    data class Checking(override val offer: UpdateOffer) : Blocking

    /** Android's "install unknown apps" setting is open for this app. */
    data class AwaitingPermission(override val offer: UpdateOffer) : Blocking

    /** Android's installer has the verified package and asks the viewer itself. */
    data class Installing(override val offer: UpdateOffer) : Blocking

    /** [attempts]: the failed attempts at [offer] in this session, this one included. */
    data class Failed(override val offer: UpdateOffer, val problem: UpdateProblem, val attempts: Int = 1) : Blocking {
        /**
         * The viewer may go on without the update: for the session on a device that cannot
         * install it, for a while once the same update failed again ([canPostpone]).
         */
        val canContinue: Boolean get() = problem == UpdateProblem.INSTALL_UNAVAILABLE || canPostpone

        /**
         * The same update failed again: the viewer may put it off for [UpdateFlow.POSTPONE_MS], and
         * nothing is installed meanwhile. Never after a package that failed its checks: it is not
         * offered again in this session, so TEKRAR DENE already opens the app.
         */
        val canPostpone: Boolean
            get() = attempts >= UpdateFlow.POSTPONE_AFTER_ATTEMPTS &&
                problem != UpdateProblem.VERIFICATION && problem != UpdateProblem.INSTALL_UNAVAILABLE
    }
}

internal enum class UpdateProblem {
    /** The package could not be downloaded: no network, a refused or a broken download. */
    DOWNLOAD,

    /** The downloaded package failed a check (checksum, package, version or signer) and was deleted. */
    VERIFICATION,

    /** The viewer came back from Android's setting without allowing installs from this app. */
    PERMISSION,

    /** Android's installer closed without installing: cancelled, or the installation failed there. */
    NOT_INSTALLED,

    /** This device has no screen for the setting or for the installer. */
    INSTALL_UNAVAILABLE,

    /** TEKRAR DENE could not ask the release again: no network, or GitHub did not answer. */
    CHECK,
}

/** What only the screen can do: open Android's own screens, and say how they ended. */
internal sealed interface UpdateCommand {
    data object OpenInstallPermission : UpdateCommand

    data class OpenInstaller(val file: File) : UpdateCommand
}

/**
 * The mandatory update, from the check to Android's installer. The app opens at once and the
 * first check waits a moment, so the last channel starts first; an update found then closes the
 * app behind it ([UpdateState.Blocking]) until Android has installed it. Only the release's
 * answer closes or opens the app: a check that cannot reach the release changes neither. A
 * release that was withdrawn, or that offers nothing this app can install, lets the app go.
 *
 * It checks only while the app is on screen ([onVisible], [onHidden]), never by polling: when the
 * app opens; on every return to it while the update is on screen, at most once per
 * [MIN_CHECK_GAP_MS], and otherwise once [CHECK_INTERVAL_MS] has passed ([RETRY_INTERVAL_MS]
 * after a check that could not reach the release); when the network comes back after such a
 * check, at most once per [MIN_CHECK_GAP_MS]; and at TEKRAR DENE, which asks the release again
 * before anything else. A check never downloads: only GÜNCELLE and TEKRAR DENE do, and a
 * package that failed verification is not downloaded again in this session.
 *
 * Nothing reaches Android's installer before it passed [UpdateDevice.verify], again before every
 * attempt, and the installer asks the viewer itself. A failure the viewer cannot get past does not
 * hold the app for ever: once the same update failed again, the viewer may put it off for
 * [POSTPONE_MS] ([onContinue]), which opens the app as it is and installs nothing.
 *
 * [clock] measures the time between checks and how long an update is put off: a clock that never
 * goes back, such as the time since the device started.
 */
internal class UpdateFlow(
    private val device: UpdateDevice,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    online: Flow<Boolean> = flowOf(true),
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Clear)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _commands = Channel<UpdateCommand>(Channel.BUFFERED)

    /** Collected while the screen is on; a command waits in it while the app is away. */
    val commands: Flow<UpdateCommand> = _commands.receiveAsFlow()

    private var visible = false
    private var checkJob: Job? = null

    /** The check under way has asked the release, and its answer is to come. */
    private var asking = false
    private var lastCheckMs: Long? = null
    private var lastLookup: UpdateLookup? = null
    private var cleaned = false

    /** The verified package of the offer on screen, kept for another attempt at installing it. */
    private var verified: File? = null

    /** A version the viewer went on past, on a device that cannot install it; not offered again in this session. */
    private var passedVersion: Long? = null

    /** A version the viewer put off after the same failure again: not offered again before its time. */
    private var postponed: Postponement? = null

    /** The offer whose attempts failed in this session, and how many did; counted anew for another offer. */
    private var failedOffer: UpdateOffer? = null
    private var failures = 0

    /** Offers whose package failed verification once downloaded: the same release would send the same file. */
    private val rejected = mutableSetOf<UpdateOffer>()

    init {
        scope.launch {
            online.collect { isOnline ->
                if (isOnline && lastLookup == UpdateLookup.Unreachable) startCheck(gapMs = MIN_CHECK_GAP_MS)
            }
        }
    }

    fun onVisible() {
        visible = true
        val interval = when {
            // The release may have been withdrawn while the app was away.
            waitsForViewer() -> MIN_CHECK_GAP_MS
            lastLookup == UpdateLookup.Unreachable -> RETRY_INTERVAL_MS
            else -> CHECK_INTERVAL_MS
        }
        if (sinceLastCheck() >= interval) startCheck()
    }

    fun onHidden() {
        visible = false
    }

    /**
     * GÜNCELLE; and TEKRAR DENE after a failure, which asks the release again first. A press while
     * a step runs waits for it.
     */
    fun onUpdate() {
        when (val current = _state.value) {
            is UpdateState.Offered -> download(current.offer)
            is UpdateState.Failed -> retry(current.offer)
            else -> Unit
        }
    }

    /**
     * The app opens without the update, which is not installed: for this session on a device that
     * cannot install it, for [POSTPONE_MS] after the same failure again, and never otherwise.
     */
    fun onContinue() {
        val current = _state.value as? UpdateState.Failed ?: return
        when {
            current.problem == UpdateProblem.INSTALL_UNAVAILABLE -> passedVersion = current.offer.versionCode
            current.canPostpone -> postponed = Postponement(current.offer.versionCode, untilMs = clock() + POSTPONE_MS)
            else -> return
        }
        verified = null
        _state.value = UpdateState.Clear
        scope.launch { device.cleanUp(keep = null) }
    }

    fun onPermissionScreenClosed() {
        val current = _state.value as? UpdateState.AwaitingPermission ?: return
        if (device.canRequestInstalls()) {
            install(current.offer)
        } else {
            fail(current.offer, UpdateProblem.PERMISSION)
        }
    }

    fun onPermissionScreenUnavailable() {
        val current = _state.value as? UpdateState.AwaitingPermission ?: return
        // Android's installer would send the viewer to this same screen, which the device does not have.
        fail(current.offer, UpdateProblem.INSTALL_UNAVAILABLE)
    }

    /** Android's installer came back while this app still runs, so it installed nothing. */
    fun onInstallerClosed() {
        val current = _state.value as? UpdateState.Installing ?: return
        fail(current.offer, UpdateProblem.NOT_INSTALLED)
    }

    fun onInstallerUnavailable() {
        val current = _state.value as? UpdateState.Installing ?: return
        fail(current.offer, UpdateProblem.INSTALL_UNAVAILABLE)
    }

    /** A check now, or once [gapMs] has passed since the last one. */
    private fun startCheck(gapMs: Long = 0) {
        if (!visible || checkJob?.isActive == true || busy()) return
        // The first check of a session lets the last channel start first.
        val wait = if (lastCheckMs == null) FIRST_CHECK_DELAY_MS else (gapMs - sinceLastCheck()).coerceAtLeast(0)
        checkJob = scope.launch {
            if (wait > 0) {
                delay(wait)
                if (!visible || busy()) return@launch
            }
            if (!cleaned) {
                cleaned = true
                // Whatever an earlier session left there: an installed update, an abandoned download.
                device.cleanUp(keep = null)
            }
            apply(lookUp())
        }
    }

    /** TEKRAR DENE: what happens next is what the release says now about [offer], the update on screen. */
    private fun retry(offer: UpdateOffer) {
        _state.value = UpdateState.Checking(offer)
        // A check that has asked already answers the press, as apply() finds the update checking;
        // one that waits for its time gives way.
        if (asking) return
        checkJob?.cancel()
        checkJob = scope.launch { apply(lookUp()) }
    }

    private suspend fun lookUp(): UpdateLookup {
        asking = true
        val lookup = try {
            device.check()
        } finally {
            asking = false
        }
        lastCheckMs = clock()
        lastLookup = lookup
        return lookup
    }

    private suspend fun apply(lookup: UpdateLookup) {
        when (val current = _state.value) {
            UpdateState.Clear -> offerable(lookup)?.let { _state.value = UpdateState.Offered(it) }
            is UpdateState.Checking -> answer(current.offer, lookup)
            is UpdateState.Offered, is UpdateState.Failed -> recheck(current, lookup)
            // A step under way ends first; the next check sees where it ended.
            is UpdateState.Downloading, is UpdateState.Verifying, is UpdateState.AwaitingPermission,
            is UpdateState.Installing,
            -> Unit
        }
    }

    /** The release's answer to TEKRAR DENE pressed on [offer]. */
    private suspend fun answer(offer: UpdateOffer, lookup: UpdateLookup) {
        val next = offerable(lookup)
        when {
            // The kept package if it still passes, otherwise a new download.
            next == offer -> install(offer)
            next != null -> download(next)
            // Withdrawn, or nothing this app can install.
            lookup != UpdateLookup.Unreachable -> lift()
            // Its package failed verification: no update this app could install is known.
            !isOfferable(offer) -> lift()
            // A package already verified here needs no answer to be installed.
            verified != null -> install(offer)
            else -> fail(offer, UpdateProblem.CHECK)
        }
    }

    /** A check the app made by itself while [current] waits on screen: it changes the offer, never downloads. */
    private suspend fun recheck(current: UpdateState.Blocking, lookup: UpdateLookup) {
        if (lookup == UpdateLookup.Unreachable) return
        val next = offerable(lookup)
        when {
            next == null -> lift()
            next != current.offer -> {
                verified = null
                _state.value = UpdateState.Offered(next)
            }

            // The release answers again: its offer replaces the failed attempt to ask it.
            current is UpdateState.Failed && current.problem == UpdateProblem.CHECK ->
                _state.value = UpdateState.Offered(next)
        }
    }

    /** Nothing to wait for: the app opens, and the update's files go. */
    private suspend fun lift() {
        verified = null
        failedOffer = null
        failures = 0
        _state.value = UpdateState.Clear
        device.cleanUp(keep = null)
    }

    /** [offer] stays on screen after one more failed attempt, counted with those before it. */
    private fun fail(offer: UpdateOffer, problem: UpdateProblem) {
        failures = if (offer == failedOffer) failures + 1 else 1
        failedOffer = offer
        _state.value = UpdateState.Failed(offer, problem, failures)
    }

    private fun offerable(lookup: UpdateLookup): UpdateOffer? =
        (lookup as? UpdateLookup.Available)?.offer?.takeIf(::isOfferable)

    private fun isOfferable(offer: UpdateOffer): Boolean =
        offer.versionCode != passedVersion && offer !in rejected && postponed?.covers(offer) != true

    private fun Postponement.covers(offer: UpdateOffer): Boolean = versionCode == offer.versionCode && clock() < untilMs

    private fun sinceLastCheck(): Long = lastCheckMs?.let { clock() - it } ?: Long.MAX_VALUE

    /** The update waits on screen for the viewer's press. */
    private fun waitsForViewer(): Boolean = _state.value.let { it is UpdateState.Offered || it is UpdateState.Failed }

    private fun busy(): Boolean = when (_state.value) {
        is UpdateState.Downloading, is UpdateState.Verifying, is UpdateState.Checking,
        is UpdateState.AwaitingPermission, is UpdateState.Installing,
        -> true

        UpdateState.Clear, is UpdateState.Offered, is UpdateState.Failed -> false
    }

    private fun download(offer: UpdateOffer) {
        verified = null
        _state.value = UpdateState.Downloading(offer, received = 0, total = null)
        scope.launch { downloadAndHandOver(offer) }
    }

    private suspend fun downloadAndHandOver(offer: UpdateOffer) {
        val file = device.download(offer) { progress -> progressed(offer, progress) }
        if (file == null) {
            fail(offer, UpdateProblem.DOWNLOAD)
            return
        }
        _state.value = UpdateState.Verifying(offer)
        val accepted = device.verify(offer, file)
        if (accepted == null) {
            rejected += offer
            device.cleanUp(keep = null)
            fail(offer, UpdateProblem.VERIFICATION)
            return
        }
        verified = accepted
        device.cleanUp(keep = accepted)
        handOver(offer, accepted)
    }

    /** Each new state redraws the screen, so only a change it shows becomes one: a whole percent, or a megabyte. */
    private fun progressed(offer: UpdateOffer, progress: DownloadProgress) {
        val next = UpdateState.Downloading(offer, progress.received, progress.total)
        val shown = _state.value as? UpdateState.Downloading
        val moved = shown == null || shown.total != next.total || when (val percent = next.percent) {
            null -> next.received - shown.received >= UNKNOWN_SIZE_STEP_BYTES
            else -> percent != shown.percent
        }
        if (moved) _state.value = next
    }

    /** Checks the kept package again before Android sees it; one that no longer passes is downloaded anew. */
    private fun install(offer: UpdateOffer) {
        val kept = verified ?: return download(offer)
        _state.value = UpdateState.Verifying(offer)
        scope.launch {
            val accepted = device.verify(offer, kept)
            if (accepted == null) {
                download(offer)
            } else {
                verified = accepted
                handOver(offer, accepted)
            }
        }
    }

    private suspend fun handOver(offer: UpdateOffer, file: File) {
        if (device.canRequestInstalls()) {
            _state.value = UpdateState.Installing(offer)
            _commands.send(UpdateCommand.OpenInstaller(file))
        } else {
            _state.value = UpdateState.AwaitingPermission(offer)
            _commands.send(UpdateCommand.OpenInstallPermission)
        }
    }

    companion object {
        /** The first check of a session waits this long after the app opens. */
        const val FIRST_CHECK_DELAY_MS = 3_000L

        /** Returning to the app checks again once this long has passed since the last check. */
        const val CHECK_INTERVAL_MS = 60L * 60 * 1000

        /** Sooner after a check that could not reach the release. */
        const val RETRY_INTERVAL_MS = 5L * 60 * 1000

        /**
         * The least time between a check and the next one the app makes by itself: on a return to
         * the update on screen, and when the network comes back. A connection that keeps dropping
         * makes no stream of requests, and GitHub answers 60 an hour from one address.
         */
        const val MIN_CHECK_GAP_MS = 15_000L

        /** The same update failing this many times in a session lets the viewer put it off. */
        const val POSTPONE_AFTER_ATTEMPTS = 2

        /**
         * How long an update the viewer put off is not offered again. It comes back at the first
         * check after that, and at once when the app opens anew: it is held in memory only.
         */
        const val POSTPONE_MS = 6L * 60 * 60 * 1000

        private const val UNKNOWN_SIZE_STEP_BYTES = 1024L * 1024
    }

    private data class Postponement(val versionCode: Long, val untilMs: Long)
}
