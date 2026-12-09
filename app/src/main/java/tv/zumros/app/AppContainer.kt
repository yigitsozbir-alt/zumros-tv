package tv.zumros.app

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import tv.zumros.app.core.channels.LineupRepository
import tv.zumros.app.core.channels.LineupStore
import tv.zumros.app.core.playback.PlaybackEngineFactory
import tv.zumros.app.core.playback.PlaybackMetrics
import tv.zumros.app.core.playback.PlaybackTuning
import tv.zumros.app.core.playlist.PlaylistRepository
import tv.zumros.app.core.xtream.XtreamAccountStore
import tv.zumros.app.data.credentials.KeystoreKeys
import tv.zumros.app.data.settings.SettingsRepository
import tv.zumros.app.playback.ExoPlaybackEngine
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** Manual dependency graph, built once in [ZumrosApplication]. Construction does no I/O. */
class AppContainer(private val context: Context) {

    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    /** For CPU work such as building the channel lineup or searching it. */
    val computationDispatcher: CoroutineDispatcher = Dispatchers.Default

    val applicationScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
        .build()

    val settingsRepository = SettingsRepository(
        SettingsRepository.createDataStore(applicationScope) { context.preferencesDataStoreFile(SETTINGS_NAME) },
    )

    val playlistRepository = PlaylistRepository(okHttpClient, File(context.filesDir, PLAYLIST_DIR), ioDispatcher)

    /** Channel numbers, order, favorites and hidden channels, per source. Saves outlive the screen. */
    val lineupRepository = LineupRepository(LineupStore(File(context.filesDir, LINEUP_DIR)), applicationScope, ioDispatcher)

    /** The Xtream Codes sign-in, encrypted with a key that stays in the Android Keystore. */
    val xtreamAccountStore = XtreamAccountStore(
        file = File(context.noBackupFilesDir, XTREAM_ACCOUNT_FILE),
        key = { KeystoreKeys.aesKey(XTREAM_KEY_ALIAS) },
        io = ioDispatcher,
    )

    val playbackTuning: PlaybackTuning by lazy {
        val activityManager = context.getSystemService(ActivityManager::class.java)
        PlaybackTuning.forDevice(activityManager.memoryClass, activityManager.isLowRamDevice)
    }

    /** Debug builds only: release builds measure nothing. */
    val playbackMetrics: PlaybackMetrics? = if (BuildConfig.DEBUG) {
        PlaybackMetrics(
            clock = SystemClock::elapsedRealtime,
            processStartMs = Process.getStartElapsedRealtime(),
            log = { Log.i(METRICS_TAG, it) },
        )
    } else {
        null
    }

    val playbackEngineFactory = PlaybackEngineFactory { events, initialBitrateEstimate ->
        ExoPlaybackEngine(context, okHttpClient, playbackTuning, initialBitrateEstimate, events)
    }

    /** Synthetic test channels bundled only in debug builds (src/debug/assets). */
    val testPlaylist: (() -> InputStream)? = if (BuildConfig.DEBUG) {
        { context.assets.open(TEST_PLAYLIST_ASSET) }
    } else {
        null
    }

    private companion object {
        const val SETTINGS_NAME = "settings"
        const val PLAYLIST_DIR = "playlist"
        const val LINEUP_DIR = "lineup"
        const val XTREAM_ACCOUNT_FILE = "xtream-account.bin"
        const val XTREAM_KEY_ALIAS = "zumros-xtream-account"
        const val TEST_PLAYLIST_ASSET = "testmode/playlist.m3u"
        const val METRICS_TAG = "ZumrosMetrics"
        const val CONNECT_TIMEOUT_S = 10L
        const val READ_TIMEOUT_S = 10L
    }
}
