package tv.zumros.app.playback

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Test
import tv.zumros.app.core.playback.MediaErrorCodes

/** The core package mirrors Media3's error codes as constants; this keeps them in step with the library. */
class PlaybackErrorCodesTest {
    @Test
    fun `mirrored error codes match Media3`() {
        val pairs = listOf(
            MediaErrorCodes.UNSPECIFIED to PlaybackException.ERROR_CODE_UNSPECIFIED,
            MediaErrorCodes.BEHIND_LIVE_WINDOW to PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
            MediaErrorCodes.TIMEOUT to PlaybackException.ERROR_CODE_TIMEOUT,
            MediaErrorCodes.IO_UNSPECIFIED to PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED to PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            MediaErrorCodes.IO_NETWORK_CONNECTION_TIMEOUT to PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            MediaErrorCodes.IO_INVALID_HTTP_CONTENT_TYPE to PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            MediaErrorCodes.IO_BAD_HTTP_STATUS to PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            MediaErrorCodes.IO_FILE_NOT_FOUND to PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            MediaErrorCodes.IO_NO_PERMISSION to PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            MediaErrorCodes.IO_CLEARTEXT_NOT_PERMITTED to PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            MediaErrorCodes.IO_READ_POSITION_OUT_OF_RANGE to PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            MediaErrorCodes.PARSING_CONTAINER_MALFORMED to PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            MediaErrorCodes.PARSING_MANIFEST_MALFORMED to PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            MediaErrorCodes.PARSING_CONTAINER_UNSUPPORTED to PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            MediaErrorCodes.PARSING_MANIFEST_UNSUPPORTED to PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            MediaErrorCodes.DECODER_INIT_FAILED to PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            MediaErrorCodes.DECODER_QUERY_FAILED to PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            MediaErrorCodes.DECODING_FAILED to PlaybackException.ERROR_CODE_DECODING_FAILED,
            MediaErrorCodes.DECODING_FORMAT_EXCEEDS_CAPABILITIES to PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            MediaErrorCodes.DECODING_FORMAT_UNSUPPORTED to PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            MediaErrorCodes.DRM_RANGE_START to PlaybackException.ERROR_CODE_DRM_UNSPECIFIED,
        )
        pairs.forEach { (mirrored, media3) -> assertEquals(media3, mirrored) }
    }
}
