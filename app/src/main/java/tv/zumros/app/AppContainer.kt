package tv.zumros.app

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import tv.zumros.app.core.account.AccountRepository
import tv.zumros.app.core.account.AccountStore
import tv.zumros.app.core.channels.LineupRepository
import tv.zumros.app.core.channels.LineupStore
import tv.zumros.app.core.net.HttpClients
import tv.zumros.app.core.playback.BufferProfile
import tv.zumros.app.core.playback.PlaybackEngineFactory
import tv.zumros.app.core.playback.PlaybackMetrics
import tv.zumros.app.core.playback.PlaybackTuning
import tv.zumros.app.core.playback.StreamSigner
import tv.zumros.app.core.playback.WebPlayerSigner
import tv.zumros.app.core.playlist.PlaylistRepository
import tv.zumros.app.core.remote.ApiClient
import tv.zumros.app.core.remote.DeviceInfo
import tv.zumros.app.core.remote.NetworkMonitor
import tv.zumros.app.core.speech.Dictation
import tv.zumros.app.core.storage.SealedFile
import tv.zumros.app.core.sync.SyncStateStore
import tv.zumros.app.core.watch.WatchRepository
import tv.zumros.app.core.watch.WatchService
import tv.zumros.app.data.credentials.KeystoreKeys
import tv.zumros.app.data.network.AndroidNetworkMonitor
import tv.zumros.app.data.settings.SettingsRepository
import tv.zumros.app.playback.ExoPlaybackEngine
import tv.zumros.app.playback.streamUserAgent
import tv.zumros.app.speech.SpeechDictation
import java.io.File
import java.io.InputStream

/** Manual dependency graph, built once in [ZumrosApplication]. Construction does no I/O. */
class AppContainer(private val context: Context) {

    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    /** For CPU work such as building the channel lineup or searching it. */
    val computationDispatcher: CoroutineDispatcher = Dispatchers.Default

    val applicationScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /** Playlist downloads and live streams have their own timeouts, over one shared connection pool. */
    val httpClients = HttpClients(OkHttpClient())

    /** Whether the device has a network at all, for the connection screen. */
    val networkMonitor: NetworkMonitor = AndroidNetworkMonitor(context)

    val settingsRepository = SettingsRepository(
        SettingsRepository.createDataStore(applicationScope) { context.preferencesDataStoreFile(SETTINGS_NAME) },
    )

    val playlistRepository = PlaylistRepository(httpClients.playlist, File(context.filesDir, PLAYLIST_DIR), ioDispatcher)

    /**
     * Channel numbers, order, favorites, hidden channels and backups, per catalog source. Saves
     * outlive the screen. Lineups kept before sign-in existed stay where they were, read-only,
     * and are adopted by the matching catalog source.
     */
    val lineupRepository = LineupRepository(
        store = LineupStore(File(context.filesDir, ACCOUNT_LINEUP_DIR)),
        scope = applicationScope,
        io = ioDispatcher,
        legacy = LineupStore(File(context.filesDir, LEGACY_LINEUP_DIR)),
    )

    /** The bearer token goes only over HTTPS; debug builds also reach a backend on the developer's machine. */
    private val apiClient = ApiClient(httpClients.playlist, token = { accountRepository.currentToken() }, allowCleartext = BuildConfig.DEBUG)

    /**
     * The account: its token and its catalog, source addresses and sign-ins included, live only in
     * a file encrypted with a key that stays in the Android Keystore. Signing out, by the user or
     * by the server, deletes it with every cached playlist and the account's lineups.
     */
    val accountRepository: AccountRepository = AccountRepository(
        api = apiClient,
        store = AccountStore(
            SealedFile(
                file = File(context.noBackupFilesDir, ACCOUNT_FILE),
                key = { KeystoreKeys.aesKey(ACCOUNT_KEY_ALIAS) },
                magic = ACCOUNT_MAGIC,
                maxBytes = ACCOUNT_MAX_BYTES,
            ),
            ioDispatcher,
        ),
        sync = SyncStateStore(File(context.filesDir, SYNC_DIR)),
        device = ::deviceInfo,
        clock = System::currentTimeMillis,
        io = ioDispatcher,
        cpu = computationDispatcher,
        defaultServer = BuildConfig.API_BASE_URL.ifEmpty { null },
        onSignedOut = {
            lineupRepository.deleteAll()
            playlistRepository.deleteAll()
        },
    )

    /** Friends and rooms, over the account's own session. */
    val watchService: WatchService by lazy { WatchRepository(apiClient, accountRepository, httpClients.playlist) }

    /** Writes down what the viewer says for a room, by the device's own speech service. */
    val dictation: Dictation by lazy { SpeechDictation(context) }

    private fun deviceInfo(): DeviceInfo {
        val television = context.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        return DeviceInfo(
            name = Build.MODEL.orEmpty().take(DEVICE_NAME_MAX).ifBlank { DEFAULT_DEVICE_NAME },
            platform = if (television) DeviceInfo.Platform.TV else DeviceInfo.Platform.PHONE,
            appVersion = BuildConfig.VERSION_NAME,
        )
    }

    /** Debug builds can choose another profile for a comparison run on the device; see [MainActivity]. */
    @Volatile
    var bufferProfile: BufferProfile = BufferProfile.BALANCED

    private val memory: Pair<Int, Boolean> by lazy {
        val activityManager = context.getSystemService(ActivityManager::class.java)
        activityManager.memoryClass to activityManager.isLowRamDevice
    }

    /** Read when the player is created, in onStart, so a profile chosen in onCreate applies. */
    val playbackTuning: PlaybackTuning
        get() = PlaybackTuning.forDevice(memory.first, memory.second, bufferProfile)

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

    /** For channels whose playlist entry names their broadcaster's token service (`zumros-token-url`). */
    val streamSigner: StreamSigner by lazy { WebPlayerSigner(httpClients.signing, userAgent = streamUserAgent(context)) }

    val playbackEngineFactory = PlaybackEngineFactory { events, initialBitrateEstimate ->
        ExoPlaybackEngine(context, httpClients.stream, playbackTuning, initialBitrateEstimate, events)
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
        const val ACCOUNT_LINEUP_DIR = "lineup/account"
        const val LEGACY_LINEUP_DIR = "lineup"
        const val SYNC_DIR = "sync"
        const val ACCOUNT_FILE = "account.bin"
        const val ACCOUNT_KEY_ALIAS = "zumros-account"
        const val ACCOUNT_MAX_BYTES = 1024L * 1024
        val ACCOUNT_MAGIC = byteArrayOf('Z'.code.toByte(), 'A'.code.toByte(), 'C'.code.toByte(), 1)
        const val DEVICE_NAME_MAX = 64
        const val DEFAULT_DEVICE_NAME = "Android"
        const val TEST_PLAYLIST_ASSET = "testmode/playlist.m3u"
        const val METRICS_TAG = "ZumrosMetrics"
    }
}
