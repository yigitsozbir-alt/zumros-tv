package tv.zumros.app.core.playback

enum class PlaybackError {
    NO_CONNECTION,
    CHANNEL_UNAVAILABLE,
    UNSUPPORTED_STREAM,
    PROTECTED_STREAM,
    STREAM_ENDED,
    PLAYBACK_FAILED,

    /** Playback kept being interrupted: falling behind the live window, or stalling, too often. */
    UNSTABLE_CONNECTION,

    /** The picture stopped while playback went on, so the sound kept playing over a still frame. */
    VIDEO_FROZEN,

    /** The server refused this client (HTTP 401 or 403), even after a pause. */
    ACCESS_DENIED,

    /** The server stayed overloaded, or kept limiting this client (HTTP 429 or 503). */
    SERVER_BUSY,

    /** The broadcaster serves this stream only in some regions, and not in this one. */
    REGION_BLOCKED,

    /** The broadcaster's services refused to sign the stream, or the stream refused a fresh signature. */
    NOT_AUTHORIZED,

    /** A service answered something other than what its stream needs: not JSON, or no address in it. */
    UNEXPECTED_RESPONSE,
}

/**
 * Media3 `PlaybackException` error codes, mirrored so this package stays free of
 * Android dependencies. `PlaybackErrorCodesTest` in the app module checks they match.
 */
object MediaErrorCodes {
    const val UNSPECIFIED = 1000
    const val BEHIND_LIVE_WINDOW = 1002
    const val TIMEOUT = 1003
    const val IO_UNSPECIFIED = 2000
    const val IO_NETWORK_CONNECTION_FAILED = 2001
    const val IO_NETWORK_CONNECTION_TIMEOUT = 2002
    const val IO_INVALID_HTTP_CONTENT_TYPE = 2003
    const val IO_BAD_HTTP_STATUS = 2004
    const val IO_FILE_NOT_FOUND = 2005
    const val IO_NO_PERMISSION = 2006
    const val IO_CLEARTEXT_NOT_PERMITTED = 2007
    const val IO_READ_POSITION_OUT_OF_RANGE = 2008
    const val PARSING_CONTAINER_MALFORMED = 3001
    const val PARSING_MANIFEST_MALFORMED = 3002
    const val PARSING_CONTAINER_UNSUPPORTED = 3003
    const val PARSING_MANIFEST_UNSUPPORTED = 3004
    const val DECODER_INIT_FAILED = 4001
    const val DECODER_QUERY_FAILED = 4002
    const val DECODING_FAILED = 4003
    const val DECODING_FORMAT_EXCEEDS_CAPABILITIES = 4004
    const val DECODING_FORMAT_UNSUPPORTED = 4005
    const val DRM_RANGE_START = 6000
    const val DRM_RANGE_END = 6999
}

sealed interface ErrorAction {
    data object RecoverAtLiveEdge : ErrorAction
    data object RetryNetwork : ErrorAction
    data object TryAsHls : ErrorAction

    /** [retrySameAddress] false: the address itself is gone, so only the channel's next one can help. */
    data class Fail(val error: PlaybackError, val retrySameAddress: Boolean = true) : ErrorAction

    /** The server is overloaded or limiting this client: ask again only after [waitMs]. */
    data class ServerBusy(val waitMs: Long) : ErrorAction

    /** The server closed a connection that was working, as live servers do now and then. */
    data object Disconnected : ErrorAction
}

/**
 * What the server said about a failed request, beyond Media3's error code. Only these
 * three facts are kept: never the address, the headers or the response body.
 */
data class StreamFailure(
    val httpStatus: Int? = null,
    /** From a `Retry-After` header given in seconds. */
    val retryAfterMs: Long? = null,
    /** The connection was reset or cut off mid-response, rather than refused or timed out. */
    val connectionDropped: Boolean = false,
)

object StreamFailures {
    private const val MAX_CAUSES = 8
    private const val MILLIS_PER_SECOND = 1_000L
    private const val MAX_RETRY_AFTER_S = 24 * 60 * 60L

    fun of(cause: Throwable?, httpStatus: Int?, headers: Map<String, List<String>>): StreamFailure = StreamFailure(
        httpStatus = httpStatus,
        retryAfterMs = retryAfterMs(headers),
        connectionDropped = dropped(cause),
    )

    private fun retryAfterMs(headers: Map<String, List<String>>): Long? {
        val value = headers.entries.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }
            ?.value?.firstOrNull()?.trim() ?: return null
        val seconds = value.toLongOrNull()?.takeIf { it >= 0 } ?: return null
        return seconds.coerceAtMost(MAX_RETRY_AFTER_S) * MILLIS_PER_SECOND
    }

    private fun dropped(cause: Throwable?): Boolean {
        var current = cause
        repeat(MAX_CAUSES) {
            val error = current ?: return false
            if (error is java.io.EOFException) return true
            val message = error.message.orEmpty().lowercase()
            when {
                error is java.net.ConnectException -> return false
                error is java.net.SocketException && ("reset" in message || "broken pipe" in message || "abort" in message) ->
                    return true
                error is java.io.IOException && message.startsWith("unexpected end of stream") -> return true
            }
            current = error.cause?.takeIf { it !== error }
        }
        return false
    }
}

object PlaybackErrors {

    const val BUSY_WAIT_MIN_MS = 2_000L
    const val BUSY_WAIT_MAX_MS = 30_000L
    const val BUSY_WAIT_DEFAULT_MS = 5_000L

    fun classify(
        errorCode: Int,
        requestedType: StreamType,
        triedHls: Boolean,
        failure: StreamFailure = StreamFailure(),
    ): ErrorAction = when (errorCode) {
        MediaErrorCodes.BEHIND_LIVE_WINDOW -> ErrorAction.RecoverAtLiveEdge

        MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED,
        MediaErrorCodes.IO_UNSPECIFIED,
        -> if (failure.connectionDropped) ErrorAction.Disconnected else ErrorAction.RetryNetwork

        MediaErrorCodes.IO_NETWORK_CONNECTION_TIMEOUT,
        MediaErrorCodes.TIMEOUT,
        -> ErrorAction.RetryNetwork

        MediaErrorCodes.IO_BAD_HTTP_STATUS -> forHttpStatus(failure)

        MediaErrorCodes.IO_FILE_NOT_FOUND,
        MediaErrorCodes.IO_NO_PERMISSION,
        MediaErrorCodes.IO_CLEARTEXT_NOT_PERMITTED,
        MediaErrorCodes.IO_INVALID_HTTP_CONTENT_TYPE,
        -> ErrorAction.Fail(PlaybackError.CHANNEL_UNAVAILABLE)

        MediaErrorCodes.PARSING_CONTAINER_UNSUPPORTED,
        MediaErrorCodes.PARSING_CONTAINER_MALFORMED,
        -> if (requestedType == StreamType.UNKNOWN && !triedHls) {
            ErrorAction.TryAsHls
        } else {
            ErrorAction.Fail(PlaybackError.UNSUPPORTED_STREAM)
        }

        MediaErrorCodes.PARSING_MANIFEST_MALFORMED,
        MediaErrorCodes.PARSING_MANIFEST_UNSUPPORTED,
        MediaErrorCodes.DECODER_INIT_FAILED,
        MediaErrorCodes.DECODER_QUERY_FAILED,
        MediaErrorCodes.DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        MediaErrorCodes.DECODING_FORMAT_UNSUPPORTED,
        -> ErrorAction.Fail(PlaybackError.UNSUPPORTED_STREAM)

        in MediaErrorCodes.DRM_RANGE_START..MediaErrorCodes.DRM_RANGE_END ->
            ErrorAction.Fail(PlaybackError.PROTECTED_STREAM)

        else -> ErrorAction.Fail(PlaybackError.PLAYBACK_FAILED)
    }

    private fun forHttpStatus(failure: StreamFailure): ErrorAction = when (failure.httpStatus) {
        HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> ErrorAction.Fail(PlaybackError.ACCESS_DENIED)
        HTTP_NOT_FOUND, HTTP_GONE -> ErrorAction.Fail(PlaybackError.CHANNEL_UNAVAILABLE, retrySameAddress = false)
        HTTP_TOO_MANY_REQUESTS, HTTP_UNAVAILABLE ->
            ErrorAction.ServerBusy(failure.retryAfterMs?.coerceIn(BUSY_WAIT_MIN_MS, BUSY_WAIT_MAX_MS) ?: BUSY_WAIT_DEFAULT_MS)
        else -> ErrorAction.Fail(PlaybackError.CHANNEL_UNAVAILABLE)
    }

    private const val HTTP_UNAUTHORIZED = 401
    private const val HTTP_FORBIDDEN = 403
    private const val HTTP_NOT_FOUND = 404
    private const val HTTP_GONE = 410
    private const val HTTP_TOO_MANY_REQUESTS = 429
    private const val HTTP_UNAVAILABLE = 503
}
