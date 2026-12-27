package tv.zumros.app

import android.Manifest
import android.content.ComponentName
import android.os.Bundle
import android.os.SystemClock
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import tv.zumros.app.core.playback.BufferProfile
import tv.zumros.app.core.playback.PlaybackMetrics
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playback.PlaybackTuning
import tv.zumros.app.core.update.UpdateCommand
import tv.zumros.app.core.update.UpdateState
import tv.zumros.app.diagnostics.DeviceFactsReader
import tv.zumros.app.diagnostics.DeviceReport
import tv.zumros.app.speech.SpeechDictation
import tv.zumros.app.ui.MainViewModel
import tv.zumros.app.ui.Overlay
import tv.zumros.app.ui.TvScreen
import tv.zumros.app.ui.isTouched
import tv.zumros.app.ui.brand.BrandSplash
import tv.zumros.app.ui.debug.MetricsOverlay
import tv.zumros.app.ui.theme.ZumrosTheme
import tv.zumros.app.ui.update.UpdateActions
import tv.zumros.app.ui.update.UpdateGate
import tv.zumros.app.ui.update.UpdatePreview
import tv.zumros.app.ui.update.UpdateViewModel
import tv.zumros.app.ui.watch.WatchSide
import tv.zumros.app.ui.watch.WatchViewModel
import tv.zumros.app.update.OtaUpdateManager
import tv.zumros.app.update.openFirst

class MainActivity : ComponentActivity() {

    private val container: AppContainer get() = (application as ZumrosApplication).container

    private val ota by lazy { OtaUpdateManager(applicationContext, container.httpClients.playlist, container.ioDispatcher) }

    private val updateViewModel: UpdateViewModel by viewModels {
        val device = ota
        val online = container.networkMonitor.online
        // The time since the device started: a wall clock set back would hold a put-off update for longer.
        viewModelFactory { initializer { UpdateViewModel(device, SystemClock::elapsedRealtime, online) } }
    }

    /** The mandatory update, in release builds only: a debug build is never offered a release. */
    private val updates: UpdateViewModel? get() = if (BuildConfig.DEBUG) null else updateViewModel

    /**
     * Debug builds only, for the UI showcase: `--es update_preview offered` shows the update
     * screen in that state ([UpdatePreview]), with nothing checked, downloaded or installed.
     */
    private val updatePreview: UpdateState.Blocking? by lazy {
        if (BuildConfig.DEBUG) UpdatePreview.named(intent?.getStringExtra(EXTRA_UPDATE_PREVIEW)) else null
    }

    /** What the update gate shows: a release build's update, or a debug build's preview of one. */
    private val updateState: StateFlow<UpdateState>? by lazy {
        updates?.flow?.state ?: updatePreview?.let { MutableStateFlow<UpdateState>(it).asStateFlow() }
    }

    // Android's own screens answer here, also to an Activity recreated while they were open.
    private val installPermissionScreen =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { updates?.flow?.onPermissionScreenClosed() }
    private val installerScreen =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { updates?.flow?.onInstallerClosed() }

    private val microphoneQuestion =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed -> watchViewModel.onMicrophone(allowed) }

    /**
     * Debug builds only: `--ez showcase true` hides what only debug builds show, the metrics
     * overlay and the test-channel button, so the UI showcase (tools/showcase) looks like a
     * release build while it signs in to a local server over http, which release builds refuse.
     */
    private val showcase: Boolean by lazy {
        BuildConfig.DEBUG && intent?.getBooleanExtra(EXTRA_SHOWCASE, false) == true
    }

    /**
     * Debug builds only, to compare buffer profiles on the device:
     * `adb shell am start -n tv.zumros.app/.MainActivity --es buffer_profile stable`.
     * It wins over the viewer's own choice in the settings; release builds never read it.
     */
    private val debugBufferProfile: BufferProfile? by lazy {
        if (BuildConfig.DEBUG) BufferProfile.named(intent?.getStringExtra(EXTRA_BUFFER_PROFILE)) else null
    }

    /**
     * Debug builds only: `--ez pairing true` signs in the way release builds do, with a code the
     * administrator approves, so the UI showcase can show that screen against a local server.
     */
    private val pairingOnly: Boolean by lazy {
        signsInByPairing(builtToPair = BuildConfig.PAIRING_ONLY, debuggable = BuildConfig.DEBUG) {
            intent?.getBooleanExtra(EXTRA_PAIRING, false) == true
        }
    }

    private val viewModel: MainViewModel by viewModels {
        // Read here, so the ViewModel, which outlives this Activity, never holds on to it.
        val container = container
        val forcedProfile = debugBufferProfile
        val pairingOnly = pairingOnly
        val appContext = applicationContext
        viewModelFactory {
            initializer {
                MainViewModel(
                    settings = container.settingsRepository,
                    playlists = container.playlistRepository,
                    lineups = container.lineupRepository,
                    accounts = container.accountRepository,
                    engineFactory = container.playbackEngineFactory,
                    metrics = container.playbackMetrics,
                    testPlaylist = container.testPlaylist?.takeUnless { showcase },
                    clock = System::currentTimeMillis,
                    computation = container.computationDispatcher,
                    network = container.networkMonitor,
                    pairingOnly = pairingOnly,
                    onBufferProfile = { profile -> container.bufferProfile = forcedProfile ?: profile },
                    deviceFacts = { DeviceFactsReader.read(appContext) },
                    signer = container.streamSigner,
                )
            }
        }
    }

    private val watchViewModel: WatchViewModel by viewModels {
        val service = container.watchService
        val player = viewModel.roomPlayer
        // The showcase's emulator has no microphone: a service of the debug build's own says the words.
        val dictation = if (showcase) {
            SpeechDictation(applicationContext) { listOf(ComponentName(packageName, SCRIPTED_SPEECH)) }
        } else {
            container.dictation
        }
        viewModelFactory { initializer { WatchViewModel(service, player, dictation) } }
    }

    /** Opens the screen of Android's that the update asks for; the viewer decides there, never this app. */
    private fun open(command: UpdateCommand) {
        val flow = updates?.flow ?: return
        when (command) {
            UpdateCommand.OpenInstallPermission ->
                if (!openFirst(ota.installPermissionIntents()) { installPermissionScreen.launch(it) }) {
                    flow.onPermissionScreenUnavailable()
                }

            is UpdateCommand.OpenInstaller -> {
                val installer = ota.installerIntent(command.file)
                when {
                    // Not a package in the update directory: nothing is handed over, and trying again verifies it anew.
                    installer == null -> flow.onInstallerClosed()
                    !openFirst(listOf(installer)) { installerScreen.launch(it) } -> flow.onInstallerUnavailable()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The window then never resizes for the on-screen keyboard, so neither does the video
        // surface; screens that need room for it (search) read its size from the insets.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        debugBufferProfile?.let { profile ->
            container.bufferProfile = profile
            DeviceReport.logTuning(container.playbackTuning)
        }
        // The player exists only between onStart and onStop; the update checks only meanwhile.
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    viewModel.onStart()
                    watchViewModel.onStart()
                    updates?.flow?.onVisible()
                }

                override fun onStop(owner: LifecycleOwner) {
                    watchViewModel.onStop()
                    viewModel.onStop()
                    updates?.flow?.onHidden()
                }
            },
        )
        // Phones have Watch Party in the browser: here it shows nothing, so it asks for nothing either.
        val watchParty = !resources.configuration.isTouched
        lifecycleScope.launch {
            viewModel.uiState.map { watchParty && it.account != null }.distinctUntilChanged().collect(watchViewModel::onAccount)
        }
        lifecycleScope.launch {
            viewModel.uiState.map { it.online }.distinctUntilChanged().collect { online -> if (online) watchViewModel.onOnline() }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                watchViewModel.microphoneAsked.collect { microphoneQuestion.launch(Manifest.permission.RECORD_AUDIO) }
            }
        }
        updateState?.let { update ->
            // From here on, so an update already in front holds the player before it starts.
            lifecycleScope.launch {
                update.map { it is UpdateState.Blocking }.distinctUntilChanged().collect(viewModel::holdPlayback)
            }
        }
        updates?.let { updates ->
            // A command from while the app was away waits until it is back on screen.
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) { updates.flow.commands.collect(::open) }
            }
        }
        val metrics = container.playbackMetrics?.takeUnless { showcase }
        setContent {
            ZumrosTheme {
                TvApp(
                    viewModel = viewModel,
                    watchViewModel = watchViewModel,
                    update = updateState ?: NoUpdate,
                    updateActions = updates ?: NoUpdateActions,
                    onLeave = { moveTaskToBack(true) },
                    metrics = metrics,
                    tuning = if (metrics != null) container.playbackTuning else null,
                )
            }
        }
    }

    private companion object {
        const val EXTRA_BUFFER_PROFILE = "buffer_profile"
        const val EXTRA_PAIRING = "pairing"
        const val EXTRA_SHOWCASE = "showcase"
        const val SCRIPTED_SPEECH = "tv.zumros.app.speech.ScriptedSpeechService"
        const val EXTRA_UPDATE_PREVIEW = "update_preview"
    }
}

private val NoUpdate: StateFlow<UpdateState> = MutableStateFlow<UpdateState>(UpdateState.Clear).asStateFlow()

private object NoUpdateActions : UpdateActions {
    override fun onUpdate() = Unit

    override fun onContinue() = Unit
}

@Composable
private fun TvApp(
    viewModel: MainViewModel,
    watchViewModel: WatchViewModel,
    update: StateFlow<UpdateState>,
    updateActions: UpdateActions,
    onLeave: () -> Unit,
    metrics: PlaybackMetrics?,
    tuning: PlaybackTuning?,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val watchState by watchViewModel.uiState.collectAsStateWithLifecycle()
    val updateState by update.collectAsStateWithLifecycle()

    ReportDrawnWhen {
        state.playback.status == PlaybackStatus.Playing ||
            (state.startupComplete && (state.overlay == Overlay.SIGN_IN || state.overlay == Overlay.SOURCES))
    }
    BackHandler(enabled = state.canGoBack, onBack = viewModel::onBack)
    // Later than the one above, so it answers first: Watch Party's pages lie over the player.
    BackHandler(enabled = watchState.canGoBack && state.overlay == Overlay.NONE, onBack = watchViewModel::onWatchBack)

    // The brand intro plays once per launch. The app starts underneath it meanwhile, the last
    // channel included; until it has gone, keys other than Back and the screen below wait.
    var splashDone by rememberSaveable { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { !splashDone && it.key != Key.Back },
    ) {
        UpdateGate(
            update = updateState,
            installedVersion = BuildConfig.VERSION_NAME,
            actions = updateActions,
            onLeave = onLeave,
        ) {
            Box(Modifier.fillMaxSize().then(if (splashDone) Modifier else Modifier.clearAndSetSemantics {})) {
                TvScreen(
                    state = state,
                    actions = viewModel,
                    onAttachSurface = { surface: SurfaceView -> viewModel.setVideoOutput(surface) },
                    onDetachSurface = { surface: SurfaceView -> viewModel.clearVideoOutput(surface) },
                    watch = remember(watchState, watchViewModel) { WatchSide(watchState, watchViewModel) },
                    debugOverlay = { modifier ->
                        if (metrics != null && tuning != null) MetricsOverlay(metrics, tuning, modifier)
                    },
                )
            }
        }
        if (!splashDone) {
            BrandSplash(ready = state.startupComplete, onFinished = { splashDone = true })
        }
    }
}
