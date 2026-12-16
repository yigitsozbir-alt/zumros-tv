package tv.zumros.app.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import tv.zumros.app.core.playback.BufferProfile
import java.io.File
import java.io.IOException

class SettingsRepository(private val dataStore: DataStore<Preferences>) : SettingsStore {

    override suspend fun load(): Settings = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map(::toSettings)
        .first()

    override suspend fun setActiveSource(id: String, updatedAtMs: Long) = edit {
        it[ACTIVE_SOURCE] = id
        it[PLAYLIST_UPDATED_AT] = updatedAtMs
        it.remove(TEST_MODE)
        it.removeLegacySource()
    }

    override suspend fun setPlaylistUpdated(updatedAtMs: Long) = edit { it[PLAYLIST_UPDATED_AT] = updatedAtMs }

    override suspend fun enterTestMode() = edit { it[TEST_MODE] = true }

    override suspend fun setLastChannel(channel: LastChannel) = edit {
        it[LAST_KEY] = channel.key
        it[LAST_NUMBER] = channel.number
        it[LAST_NAME] = channel.name
        it[LAST_URL] = channel.streamUrl
        it[LAST_DRM] = channel.drmProtected
        it.setOrRemove(LAST_GROUP, channel.group)
        it.setOrRemove(LAST_USER_AGENT, channel.userAgent)
        it.setOrRemove(LAST_REFERRER, channel.referrer)
        it.setOrRemove(LAST_SOURCE, channel.sourceId)
        it.setOrRemove(LAST_TOKEN_URL, channel.tokenUrl)
    }

    override suspend fun clearLastChannel() = edit {
        it.remove(LAST_KEY)
        it.remove(LAST_NUMBER)
        it.remove(LAST_NAME)
        it.remove(LAST_GROUP)
        it.remove(LAST_URL)
        it.remove(LAST_USER_AGENT)
        it.remove(LAST_REFERRER)
        it.remove(LAST_DRM)
        it.remove(LAST_SOURCE)
        it.remove(LAST_TOKEN_URL)
    }

    override suspend fun setBandwidthEstimate(bitsPerSecond: Long) = edit { it[BANDWIDTH_ESTIMATE] = bitsPerSecond }

    override suspend fun setServer(address: String) = edit { it[SERVER] = address }

    override suspend fun setRememberSession(remember: Boolean) = edit { it[REMEMBER_SESSION] = remember }

    override suspend fun setViewerPrefs(prefs: ViewerPrefs) = edit {
        it[ASPECT_MODE] = prefs.aspectMode.name
        it[BANNER_SECONDS] = prefs.bannerSeconds
        it[BUFFER_PROFILE] = prefs.bufferProfile.name
        it[CLOCK_ALWAYS] = prefs.clockAlways
    }

    override suspend fun clearAccountData() = edit { prefs ->
        val keep = prefs[SERVER]
        val bandwidth = prefs[BANDWIDTH_ESTIMATE]
        val remember = prefs[REMEMBER_SESSION]
        val aspect = prefs[ASPECT_MODE]
        val banner = prefs[BANNER_SECONDS]
        val buffer = prefs[BUFFER_PROFILE]
        val clock = prefs[CLOCK_ALWAYS]
        prefs.clear()
        keep?.let { prefs[SERVER] = it }
        bandwidth?.let { prefs[BANDWIDTH_ESTIMATE] = it }
        remember?.let { prefs[REMEMBER_SESSION] = it }
        aspect?.let { prefs[ASPECT_MODE] = it }
        banner?.let { prefs[BANNER_SECONDS] = it }
        buffer?.let { prefs[BUFFER_PROFILE] = it }
        clock?.let { prefs[CLOCK_ALWAYS] = it }
    }

    /** Playlist addresses of versions that imported playlists on the device. */
    private fun MutablePreferences.removeLegacySource() {
        remove(LEGACY_SOURCE_KIND)
        remove(LEGACY_PLAYLIST_URL)
    }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        try {
            dataStore.edit { block(it) }
        } catch (e: IOException) {
            // Settings are a cache of user choices; a failed write keeps the previous value.
        }
    }

    private fun toSettings(prefs: Preferences): Settings {
        val key = prefs[LAST_KEY]
        val url = prefs[LAST_URL]
        val last = if (key != null && url != null) {
            LastChannel(
                key = key,
                number = prefs[LAST_NUMBER] ?: 0,
                name = prefs[LAST_NAME].orEmpty(),
                group = prefs[LAST_GROUP],
                streamUrl = url,
                userAgent = prefs[LAST_USER_AGENT],
                referrer = prefs[LAST_REFERRER],
                drmProtected = prefs[LAST_DRM] ?: false,
                sourceId = prefs[LAST_SOURCE],
                tokenUrl = prefs[LAST_TOKEN_URL],
            )
        } else {
            null
        }
        return Settings(
            activeSourceId = prefs[ACTIVE_SOURCE],
            playlistUpdatedAtMs = prefs[PLAYLIST_UPDATED_AT],
            testMode = prefs[TEST_MODE] ?: false,
            lastChannel = last,
            bandwidthEstimateBps = prefs[BANDWIDTH_ESTIMATE],
            server = prefs[SERVER],
            rememberSession = prefs[REMEMBER_SESSION] ?: true,
            viewer = ViewerPrefs(
                aspectMode = AspectMode.entries.firstOrNull { it.name == prefs[ASPECT_MODE] } ?: AspectMode.FIT,
                bannerSeconds = prefs[BANNER_SECONDS]?.takeIf { it in ViewerPrefs.BANNER_SECONDS } ?: ViewerPrefs.DEFAULT_BANNER_SECONDS,
                bufferProfile = BufferProfile.entries.firstOrNull { it.name == prefs[BUFFER_PROFILE] } ?: BufferProfile.BALANCED,
                clockAlways = prefs[CLOCK_ALWAYS] ?: false,
            ),
        )
    }

    private fun MutablePreferences.setOrRemove(key: Preferences.Key<String>, value: String?) {
        if (value == null) remove(key) else this[key] = value
    }

    companion object {
        private val ACTIVE_SOURCE = stringPreferencesKey("active_source")
        private val SERVER = stringPreferencesKey("server")
        private val REMEMBER_SESSION = booleanPreferencesKey("remember_session")
        private val LEGACY_SOURCE_KIND = stringPreferencesKey("source_kind")
        private val LEGACY_PLAYLIST_URL = stringPreferencesKey("playlist_url")
        private val PLAYLIST_UPDATED_AT = longPreferencesKey("playlist_updated_at")
        private val TEST_MODE = booleanPreferencesKey("test_mode")
        private val LAST_KEY = stringPreferencesKey("last_channel_key")
        private val LAST_NUMBER = intPreferencesKey("last_channel_number")
        private val LAST_NAME = stringPreferencesKey("last_channel_name")
        private val LAST_GROUP = stringPreferencesKey("last_channel_group")
        private val LAST_URL = stringPreferencesKey("last_channel_url")
        private val LAST_USER_AGENT = stringPreferencesKey("last_channel_user_agent")
        private val LAST_REFERRER = stringPreferencesKey("last_channel_referrer")
        private val LAST_DRM = booleanPreferencesKey("last_channel_drm")
        private val LAST_SOURCE = stringPreferencesKey("last_channel_source")
        private val LAST_TOKEN_URL = stringPreferencesKey("last_channel_token_url")
        private val BANDWIDTH_ESTIMATE = longPreferencesKey("bandwidth_estimate_bps")
        private val ASPECT_MODE = stringPreferencesKey("aspect_mode")
        private val BANNER_SECONDS = intPreferencesKey("banner_seconds")
        private val BUFFER_PROFILE = stringPreferencesKey("buffer_profile")
        private val CLOCK_ALWAYS = booleanPreferencesKey("clock_always")

        /** [file] must end in `.preferences_pb`. A corrupt file is replaced by defaults instead of failing every read. */
        fun createDataStore(scope: CoroutineScope, file: () -> File): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = file,
            )
    }
}
