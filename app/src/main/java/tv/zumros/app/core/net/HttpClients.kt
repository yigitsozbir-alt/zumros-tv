package tv.zumros.app.core.net

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * The app's two HTTP configurations, built from one client so they share its connection pool
 * and dispatcher: a provider sees connections reused, never a second pool.
 * - [playlist]: playlist, EPG and Xtream channel-list downloads. A large list may take minutes
 *   in all, so it has a generous deadline, but it must keep moving.
 * - [stream]: live stream requests through Media3. A live stream never ends, so it has no
 *   deadline in all; a read that waits longer than [STREAM_READ_TIMEOUT_MS] is a stall.
 *
 * The values are starting points, not measured against real providers.
 */
class HttpClients(base: OkHttpClient) {

    val playlist: OkHttpClient = base.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(PLAYLIST_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(PLAYLIST_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    val stream: OkHttpClient = base.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(STREAM_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    companion object {
        const val CONNECT_TIMEOUT_MS = 10_000L

        /** A large Xtream account can take this long to send the first byte of its channel list. */
        const val PLAYLIST_READ_TIMEOUT_MS = 30_000L

        /** The 20 MiB size limit at about 1 Mbit/s, with room to spare. */
        const val PLAYLIST_CALL_TIMEOUT_MS = 5 * 60_000L

        const val STREAM_READ_TIMEOUT_MS = 15_000L
    }
}
