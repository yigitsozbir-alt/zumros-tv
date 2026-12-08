package tv.zumros.app.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import tv.zumros.app.core.playback.hardwareFirst

/**
 * Media3's default decoder list with hardware-accelerated decoders moved to the front.
 * Decoder fallback is enabled on the renderers, so a failing hardware decoder falls
 * back to the next entry instead of failing playback.
 */
@OptIn(UnstableApi::class)
object HardwareFirstCodecSelector : MediaCodecSelector {
    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean,
    ): List<MediaCodecInfo> = hardwareFirst(
        MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder),
    ) { it.hardwareAccelerated }
}
