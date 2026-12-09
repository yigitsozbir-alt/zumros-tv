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
import java.io.File
import java.io.IOException

class SettingsRepository(private val dataStore: DataStore<Preferences>) : SettingsStore {

    override suspend fun load(): Settings = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map(::toSettings)
        .first()

    override suspend fun setPlaylist(url: String, updatedAtMs: Long) = edit {
        it[SOURCE_KIND] = SOURCE_M3U_URL
        it[PLAYLIST_URL] = url
        it[PLAYLIST_UPDATED_AT] = updatedAtMs
        it.remove(TEST_MODE)
    }

    override suspend fun setXtreamSource(updatedAtMs: Long) = edit {
        it[SOURCE_KIND] = SOURCE_XTREAM
        it[PLAYLIST_UPDATED_AT] = updatedAtMs
        it.remove(TEST_MODE)
    }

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
    }

    override suspend fun setBandwidthEstimate(bitsPerSecond: Long) = edit { it[BANDWIDTH_ESTIMATE] = bitsPerSecond }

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
            )
        } else {
            null
        }
        val playlistUrl = prefs[PLAYLIST_URL]
        val source = when {
            prefs[SOURCE_KIND] == SOURCE_XTREAM -> SourceKind.XTREAM
            playlistUrl != null -> SourceKind.M3U_URL
            else -> null
        }
        return Settings(
            source = source,
            playlistUrl = playlistUrl,
            playlistUpdatedAtMs = prefs[PLAYLIST_UPDATED_AT],
            testMode = prefs[TEST_MODE] ?: false,
            lastChannel = last,
            bandwidthEstimateBps = prefs[BANDWIDTH_ESTIMATE],
        )
    }

    private fun MutablePreferences.setOrRemove(key: Preferences.Key<String>, value: String?) {
        if (value == null) remove(key) else this[key] = value
    }

    companion object {
        private val SOURCE_KIND = stringPreferencesKey("source_kind")
        private const val SOURCE_M3U_URL = "m3u_url"
        private const val SOURCE_XTREAM = "xtream"
        private val PLAYLIST_URL = stringPreferencesKey("playlist_url")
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
        private val BANDWIDTH_ESTIMATE = longPreferencesKey("bandwidth_estimate_bps")

        /** [file] must end in `.preferences_pb`. A corrupt file is replaced by defaults instead of failing every read. */
        fun createDataStore(scope: CoroutineScope, file: () -> File): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = file,
            )
    }
}
