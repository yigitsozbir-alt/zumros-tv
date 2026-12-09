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
    data class Fail(val error: PlaybackError) : ErrorAction
}

object PlaybackErrors {

    fun classify(errorCode: Int, requestedType: StreamType, triedHls: Boolean): ErrorAction = when (errorCode) {
        MediaErrorCodes.BEHIND_LIVE_WINDOW -> ErrorAction.RecoverAtLiveEdge

        MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED,
        MediaErrorCodes.IO_NETWORK_CONNECTION_TIMEOUT,
        MediaErrorCodes.IO_UNSPECIFIED,
        MediaErrorCodes.TIMEOUT,
        -> ErrorAction.RetryNetwork

        MediaErrorCodes.IO_BAD_HTTP_STATUS,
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
}
