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

    /** Android's "install unknown apps" setting is open for this app. */
    data class AwaitingPermission(override val offer: UpdateOffer) : Blocking

    /** Android's installer has the verified package and asks the viewer itself. */
    data class Installing(override val offer: UpdateOffer) : Blocking

    data class Failed(override val offer: UpdateOffer, val problem: UpdateProblem) : Blocking {
        /** Only a device that cannot install from inside the app lets the viewer go on without the update. */
        val canContinue: Boolean get() = problem == UpdateProblem.INSTALL_UNAVAILABLE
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
}

/** What only the screen can do: open Android's own screens, and say how they ended. */
internal sealed interface UpdateCommand {
    data object OpenInstallPermission : UpdateCommand

    data class OpenInstaller(val file: File) : UpdateCommand
}

/**
 * The mandatory update, from the check to Android's installer. The app opens at once and the
 * first check waits a moment, so the last channel starts first; an update found then closes the
 * app behind it ([UpdateState.Blocking]) until Android has installed it. A check that cannot
 * reach the release never closes it.
 *
 * It checks only while the app is on screen ([onVisible], [onHidden]): when the app opens, on
 * returning to it once [CHECK_INTERVAL_MS] has passed ([RETRY_INTERVAL_MS] after a check that
 * could not reach the release), and when the network comes back after such a check. Never by
 * polling.
 *
 * Nothing reaches Android's installer before it passed [UpdateDevice.verify], again before every
 * attempt, and the installer asks the viewer itself.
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
    private var lastCheckMs: Long? = null
    private var lastLookup: UpdateLookup? = null
    private var cleaned = false

    /** The verified package of the offer on screen, kept for another attempt at installing it. */
    private var verified: File? = null

    /** A version the viewer went on past, on a device that cannot install it; not offered again in this session. */
    private var passedVersion: Long? = null

    init {
        scope.launch {
            online.collect { isOnline ->
                if (isOnline && lastLookup == UpdateLookup.Unreachable) startCheck()
            }
        }
    }

    fun onVisible() {
        visible = true
        val last = lastCheckMs
        val interval = if (lastLookup == UpdateLookup.Unreachable) RETRY_INTERVAL_MS else CHECK_INTERVAL_MS
        if (last == null || clock() - last >= interval) startCheck()
    }

    fun onHidden() {
        visible = false
    }

    /** GÜNCELLE, and TEKRAR DENE after a failure. A press while a step runs waits for it. */
    fun onUpdate() {
        when (val current = _state.value) {
            is UpdateState.Offered -> download(current.offer)
            is UpdateState.Failed -> when (current.problem) {
                UpdateProblem.DOWNLOAD, UpdateProblem.VERIFICATION -> download(current.offer)
                UpdateProblem.PERMISSION, UpdateProblem.NOT_INSTALLED, UpdateProblem.INSTALL_UNAVAILABLE ->
                    install(current.offer)
            }

            else -> Unit
        }
    }

    /** Only where the device cannot install the update: the app opens without it for this session. */
    fun onContinue() {
        val current = _state.value as? UpdateState.Failed ?: return
        if (!current.canContinue) return
        passedVersion = current.offer.versionCode
        verified = null
        _state.value = UpdateState.Clear
        scope.launch { device.cleanUp(keep = null) }
    }

    fun onPermissionScreenClosed() {
        val current = _state.value as? UpdateState.AwaitingPermission ?: return
        if (device.canRequestInstalls()) {
            install(current.offer)
        } else {
            _state.value = UpdateState.Failed(current.offer, UpdateProblem.PERMISSION)
        }
    }

    fun onPermissionScreenUnavailable() {
        val current = _state.value as? UpdateState.AwaitingPermission ?: return
        // Android's installer would send the viewer to this same screen, which the device does not have.
        _state.value = UpdateState.Failed(current.offer, UpdateProblem.INSTALL_UNAVAILABLE)
    }

    /** Android's installer came back while this app still runs, so it installed nothing. */
    fun onInstallerClosed() {
        val current = _state.value as? UpdateState.Installing ?: return
        _state.value = UpdateState.Failed(current.offer, UpdateProblem.NOT_INSTALLED)
    }

    fun onInstallerUnavailable() {
        val current = _state.value as? UpdateState.Installing ?: return
        _state.value = UpdateState.Failed(current.offer, UpdateProblem.INSTALL_UNAVAILABLE)
    }

    private fun startCheck() {
        if (!visible || checkJob?.isActive == true || busy()) return
        val first = lastCheckMs == null
        checkJob = scope.launch {
            // The last channel starts first; the release can wait a moment.
            if (first) delay(FIRST_CHECK_DELAY_MS)
            if (!visible) return@launch
            if (!cleaned) {
                cleaned = true
                // Whatever an earlier session left there: an installed update, an abandoned download.
                device.cleanUp(keep = null)
            }
            val lookup = device.check()
            lastCheckMs = clock()
            lastLookup = lookup
            apply(lookup)
        }
    }

    private fun apply(lookup: UpdateLookup) {
        val current = _state.value
        if (busy()) return
        when (lookup) {
            is UpdateLookup.Available -> {
                val offer = lookup.offer
                when (current) {
                    UpdateState.Clear -> if (offer.versionCode != passedVersion) _state.value = UpdateState.Offered(offer)
                    is UpdateState.Blocking -> if (offer.versionCode != current.offer.versionCode) {
                        verified = null
                        _state.value = UpdateState.Offered(offer)
                    }
                }
            }

            // The release was withdrawn, or this app is already as new: nothing to wait for.
            UpdateLookup.UpToDate -> if (current is UpdateState.Blocking) {
                verified = null
                _state.value = UpdateState.Clear
            }

            UpdateLookup.Unreachable -> Unit
        }
    }

    private fun busy(): Boolean = when (_state.value) {
        is UpdateState.Downloading, is UpdateState.Verifying, is UpdateState.AwaitingPermission,
        is UpdateState.Installing,
        -> true

        else -> false
    }

    private fun download(offer: UpdateOffer) {
        verified = null
        _state.value = UpdateState.Downloading(offer, received = 0, total = null)
        scope.launch { downloadAndHandOver(offer) }
    }

    private suspend fun downloadAndHandOver(offer: UpdateOffer) {
        val file = device.download(offer) { progress -> progressed(offer, progress) }
        if (file == null) {
            _state.value = UpdateState.Failed(offer, UpdateProblem.DOWNLOAD)
            return
        }
        _state.value = UpdateState.Verifying(offer)
        val accepted = device.verify(offer, file)
        if (accepted == null) {
            device.cleanUp(keep = null)
            _state.value = UpdateState.Failed(offer, UpdateProblem.VERIFICATION)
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

        private const val UNKNOWN_SIZE_STEP_BYTES = 1024L * 1024
    }
}
