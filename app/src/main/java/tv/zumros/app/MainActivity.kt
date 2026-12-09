package tv.zumros.app

import android.os.Bundle
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import tv.zumros.app.core.playback.BufferProfile
import tv.zumros.app.core.playback.PlaybackMetrics
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playback.PlaybackTuning
import tv.zumros.app.ui.MainViewModel
import tv.zumros.app.ui.Overlay
import tv.zumros.app.ui.TvScreen
import tv.zumros.app.diagnostics.DeviceReport
import tv.zumros.app.ui.debug.MetricsOverlay
import tv.zumros.app.ui.theme.ZumrosTheme

class MainActivity : ComponentActivity() {

    private val container: AppContainer get() = (application as ZumrosApplication).container

    private val viewModel: MainViewModel by viewModels {
        viewModelFactory {
            initializer {
                MainViewModel(
                    settings = container.settingsRepository,
                    playlists = container.playlistRepository,
                    lineups = container.lineupRepository,
                    accounts = container.accountRepository,
                    engineFactory = container.playbackEngineFactory,
                    metrics = container.playbackMetrics,
                    testPlaylist = container.testPlaylist,
                    clock = System::currentTimeMillis,
                    computation = container.computationDispatcher,
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The window then never resizes for the on-screen keyboard, so neither does the video
        // surface; screens that need room for it (search) read its size from the insets.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (BuildConfig.DEBUG) chooseBufferProfile()
        // The player exists only between onStart and onStop.
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = viewModel.onStart()

                override fun onStop(owner: LifecycleOwner) = viewModel.onStop()
            },
        )
        val metrics = container.playbackMetrics
        setContent {
            ZumrosTheme {
                TvApp(viewModel, metrics, if (metrics != null) container.playbackTuning else null)
            }
        }
    }

    /**
     * Debug builds only, to compare buffer profiles on the device:
     * `adb shell am start -n tv.zumros.app/.MainActivity --es buffer_profile stable`.
     * It applies from the next start of the player; release builds always use the default.
     */
    private fun chooseBufferProfile() {
        val profile = BufferProfile.named(intent?.getStringExtra(EXTRA_BUFFER_PROFILE)) ?: return
        container.bufferProfile = profile
        DeviceReport.logTuning(container.playbackTuning)
    }

    private companion object {
        const val EXTRA_BUFFER_PROFILE = "buffer_profile"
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
