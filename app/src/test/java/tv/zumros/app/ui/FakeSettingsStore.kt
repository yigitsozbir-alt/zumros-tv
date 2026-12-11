package tv.zumros.app.ui

import kotlinx.coroutines.CompletableDeferred
import tv.zumros.app.data.settings.LastChannel
import tv.zumros.app.data.settings.Settings
import tv.zumros.app.data.settings.SettingsStore
import tv.zumros.app.data.settings.ViewerPrefs

internal class FakeSettingsStore : SettingsStore {
    var value = Settings()

    /** When set, the next source write waits for it, so a test can run other work in between. */
    var sourceWriteGate: CompletableDeferred<Unit>? = null

    private suspend fun passGate() {
        val gate = sourceWriteGate ?: return
        sourceWriteGate = null
        gate.await()
    }

    override suspend fun load(): Settings = value

    override suspend fun setActiveSource(id: String, updatedAtMs: Long) {
        passGate()
        value = value.copy(activeSourceId = id, playlistUpdatedAtMs = updatedAtMs, testMode = false)
    }

    override suspend fun setPlaylistUpdated(updatedAtMs: Long) {
        passGate()
        value = value.copy(playlistUpdatedAtMs = updatedAtMs)
    }

    override suspend fun enterTestMode() {
        value = value.copy(testMode = true)
    }

    override suspend fun setLastChannel(channel: LastChannel) {
        value = value.copy(lastChannel = channel)
    }

    override suspend fun clearLastChannel() {
        value = value.copy(lastChannel = null)
    }

    override suspend fun setBandwidthEstimate(bitsPerSecond: Long) {
        value = value.copy(bandwidthEstimateBps = bitsPerSecond)
    }

    override suspend fun setServer(address: String) {
        value = value.copy(server = address)
    }

    override suspend fun setRememberSession(remember: Boolean) {
        value = value.copy(rememberSession = remember)
    }

    override suspend fun setViewerPrefs(prefs: ViewerPrefs) {
        value = value.copy(viewer = prefs)
    }

    override suspend fun clearAccountData() {
        value = Settings(
            server = value.server,
            bandwidthEstimateBps = value.bandwidthEstimateBps,
            rememberSession = value.rememberSession,
            viewer = value.viewer,
        )
    }
}
