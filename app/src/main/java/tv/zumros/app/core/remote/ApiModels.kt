package tv.zumros.app.core.remote

import tv.zumros.app.core.xtream.XtreamAccount

/** What the server is told about this device when it signs in (`DeviceInfo` in `docs/api.md`). */
data class DeviceInfo(val name: String, val platform: Platform, val appVersion: String) {
    enum class Platform(val wire: String) { TV("android-tv"), PHONE("android-phone") }
}

data class KdfParams(val iterations: Int, val salt: ByteArray) {
    override fun equals(other: Any?): Boolean =
        other is KdfParams && other.iterations == iterations && other.salt.contentEquals(salt)

    override fun hashCode(): Int = 31 * iterations + salt.contentHashCode()
}

enum class Role { ADMIN, USER }

data class RemoteUser(val id: String, val username: String, val displayName: String, val role: Role)

data class RemoteSession(val user: RemoteUser, val deviceId: String, val serverTime: Long)

/** A new session: [token] is the device's bearer token, kept only in encrypted storage. */
data class SignedIn(val token: String, val session: RemoteSession) {
    override fun toString(): String = "SignedIn(token=<redacted>, session=$session)"
}

/** One source the signed-in user may play. Its address or credentials are secret. */
data class CatalogSource(
    val id: String,
    val name: String,
    val position: Int,
    val version: Int,
    val config: Config,
) {
    sealed interface Config {
        data class M3u(val url: String) : Config {
            override fun toString(): String = "M3u(<redacted>)"
        }

        data class Xtream(val account: XtreamAccount) : Config
    }
}

data class Catalog(val revision: String, val etag: String?, val sources: List<CatalogSource>)

/** A synced document (`docs/api.md` §4.1): [body] is the JSON object as parsed. */
data class RemoteDoc(val rev: Long, val updatedAt: Long, val body: Map<String, Any?>)

data class SigninCode(val code: String, val expiresAt: Long)

/** A pairing the server opened for this device: [code] is what the TV shows the administrator. */
data class PairingCode(val id: String, val code: String, val expiresAt: Long, val intervalSeconds: Int)

/** A pairing check (`POST /pairing/{id}/claim`): still waiting, or approved with a device token. */
sealed interface PairingClaim {
    data object Pending : PairingClaim
    data class Approved(val signedIn: SignedIn) : PairingClaim
}

data class HistoryEntry(
    val sourceId: String,
    val channelKeyHash: String,
    val channelName: String,
    val startedAt: Long,
    val watchedSeconds: Int,
)

/** A device report (`docs/api.md` §4.3). Never holds an address, token or credential. */
data class DeviceEvent(
    val at: Long,
    val kind: Kind,
    val sourceId: String? = null,
    val channelKeyHash: String? = null,
    val code: String? = null,
    val stats: PlaylistStats? = null,
) {
    enum class Kind(val wire: String) {
        PLAYBACK_ERROR("playback_error"),
        PLAYLIST_ERROR("playlist_error"),
        PLAYLIST_LOADED("playlist_loaded"),
    }

    data class PlaylistStats(val channels: Int, val categories: Int, val skipped: Int, val truncated: Boolean)
}

sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>

    /** The resource has not changed since the ETag the client sent. */
    data object NotModified : ApiResult<Nothing>

    data class Failed(val error: ApiError) : ApiResult<Nothing>
}

sealed interface ApiError {
    /** The session is gone: revoked, expired or its user disabled. The device must sign out. */
    data object Unauthorized : ApiError
    data object InvalidCredentials : ApiError
    data object AccountDisabled : ApiError
    data object Forbidden : ApiError
    data object NotFound : ApiError
    data class RateLimited(val retryAfterSeconds: Long?) : ApiError

    /** A document write lost a race; [current] is the stored document to merge with. */
    data class PreconditionFailed(val current: RemoteDoc?) : ApiError
    data class Rejected(val status: Int, val code: String?) : ApiError

    /** No answer: no connection, a timeout, or an address that is not the server. */
    data object Network : ApiError

    /** The server answered with something that is not the API. */
    data object BadResponse : ApiError

    /** No server address is configured, or it is not a usable address. */
    data object NoServer : ApiError
}

fun <T> ApiResult<T>.valueOrNull(): T? = (this as? ApiResult.Ok<T>)?.value
