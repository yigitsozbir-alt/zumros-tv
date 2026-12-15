package tv.zumros.app

import android.app.AlertDialog
import android.os.Bundle
import android.widget.Toast
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import tv.zumros.app.core.playback.BufferProfile
import tv.zumros.app.core.playback.PlaybackMetrics
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playback.PlaybackTuning
import tv.zumros.app.diagnostics.DeviceFactsReader
import tv.zumros.app.diagnostics.DeviceReport
import tv.zumros.app.ui.MainViewModel
import tv.zumros.app.ui.Overlay
import tv.zumros.app.ui.TvScreen
import tv.zumros.app.ui.brand.BrandSplash
import tv.zumros.app.ui.debug.MetricsOverlay
import tv.zumros.app.ui.theme.ZumrosTheme
import tv.zumros.app.core.update.UpdateOffer
import tv.zumros.app.update.OtaUpdateManager
import java.io.File

class MainActivity : ComponentActivity() {

    private val container: AppContainer get() = (application as ZumrosApplication).container
    private val otaManager by lazy {
        OtaUpdateManager(applicationContext, container.httpClients.playlist, container.ioDispatcher)
    }
    private var updateCheckStarted = false
    private var pendingOtaFile: File? = null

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
                    atvLiveResolver = container.atvLiveResolver,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!BuildConfig.DEBUG && !updateCheckStarted) {
            updateCheckStarted = true
            lifecycleScope.launch {
                val update = otaManager.findUpdate() ?: return@launch
                if (!isFinishing) showUpdateDialog(update)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from the system's "install unknown apps" setting, which the viewer was sent to.
        val pending = pendingOtaFile
        if (pending != null && packageManager.canRequestPackageInstalls()) {
            pendingOtaFile = null
            if (otaManager.requestInstall(pending) != OtaUpdateManager.InstallRequest.STARTED) {
                toast(R.string.update_not_started)
            }
        }
    }

    private fun showUpdateDialog(update: UpdateOffer) {
        AlertDialog.Builder(this)
            .setTitle(R.string.update_title)
            .setMessage(getString(R.string.update_message, update.versionName))
            .setPositiveButton(R.string.update_install) { _, _ -> lifecycleScope.launch { installUpdate(update) } }
            .setNegativeButton(R.string.update_later, null)
            .show()
    }

    private suspend fun installUpdate(update: UpdateOffer) {
        val file = otaManager.downloadAndVerify(update)
        if (file == null) {
            toast(R.string.update_not_verified)
            return
        }
        when (otaManager.requestInstall(file)) {
            OtaUpdateManager.InstallRequest.STARTED -> Unit
            OtaUpdateManager.InstallRequest.NEEDS_PERMISSION -> pendingOtaFile = file
            OtaUpdateManager.InstallRequest.UNAVAILABLE -> toast(R.string.update_installer_unavailable)
        }
    }

    private fun toast(@StringRes text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        // The window then never resizes for the on-screen keyboard, so neither does the video
        // surface; screens that need room for it (search) read its size from the insets.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        debugBufferProfile?.let { profile ->
            container.bufferProfile = profile
            DeviceReport.logTuning(container.playbackTuning)
        }
        // The player exists only between onStart and onStop.
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = viewModel.onStart()

                override fun onStop(owner: LifecycleOwner) = viewModel.onStop()
            },
        )
        val metrics = container.playbackMetrics?.takeUnless { showcase }
        setContent {
            ZumrosTheme {
                TvApp(viewModel, metrics, if (metrics != null) container.playbackTuning else null)
            }
        }
    }

    private companion object {
        const val EXTRA_BUFFER_PROFILE = "buffer_profile"
        const val EXTRA_PAIRING = "pairing"
        const val EXTRA_SHOWCASE = "showcase"
    }
}

@Composable
private fun TvApp(viewModel: MainViewModel, metrics: PlaybackMetrics?, tuning: PlaybackTuning?) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    ReportDrawnWhen {
        state.playback.status == PlaybackStatus.Playing ||
            (state.startupComplete && (state.overlay == Overlay.SIGN_IN || state.overlay == Overlay.SOURCES))
    }
    BackHandler(enabled = state.canGoBack, onBack = viewModel::onBack)

    // The brand intro plays once per launch. The app starts underneath it meanwhile, the last
    // channel included; until it has gone, keys other than Back and the screen below wait.
    var splashDone by rememberSaveable { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { !splashDone && it.key != Key.Back },
    ) {
        Box(Modifier.fillMaxSize().then(if (splashDone) Modifier else Modifier.clearAndSetSemantics {})) {
            TvScreen(
                state = state,
                actions = viewModel,
                onAttachSurface = { surface: SurfaceView -> viewModel.setVideoOutput(surface) },
                onDetachSurface = { surface: SurfaceView -> viewModel.clearVideoOutput(surface) },
                debugOverlay = { modifier ->
                    if (metrics != null && tuning != null) MetricsOverlay(metrics, tuning, modifier)
                },
            )
        }
        if (!splashDone) {
            BrandSplash(ready = state.startupComplete, onFinished = { splashDone = true })
        }
    }
}
