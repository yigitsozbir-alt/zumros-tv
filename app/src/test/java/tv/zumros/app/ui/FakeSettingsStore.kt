package tv.zumros.app.ui

import kotlinx.coroutines.CompletableDeferred
import tv.zumros.app.data.settings.LastChannel
import tv.zumros.app.data.settings.Settings
import tv.zumros.app.data.settings.SettingsStore
import tv.zumros.app.data.settings.SourceKind

internal class FakeSettingsStore : SettingsStore {
    var value = Settings()

    /** When set, the next playlist-source write waits for it, so a test can run other work in between. */
    var sourceWriteGate: CompletableDeferred<Unit>? = null

    private suspend fun passGate() {
        val gate = sourceWriteGate ?: return
        sourceWriteGate = null
        gate.await()
    }

    override suspend fun load(): Settings = value

    override suspend fun setPlaylist(url: String, updatedAtMs: Long) {
        passGate()
        value = value.copy(
            source = SourceKind.M3U_URL,
            playlistUrl = url,
            playlistUpdatedAtMs = updatedAtMs,
            testMode = false,
        )
    }

    override suspend fun setXtreamSource(updatedAtMs: Long) {
        passGate()
        value = value.copy(source = SourceKind.XTREAM, playlistUpdatedAtMs = updatedAtMs, testMode = false)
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
}
