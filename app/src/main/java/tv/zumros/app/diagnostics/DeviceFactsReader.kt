package tv.zumros.app.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import tv.zumros.app.BuildConfig
import tv.zumros.app.ui.DecoderFact
import tv.zumros.app.ui.DeviceFacts
import tv.zumros.app.ui.DisplayFact

/**
 * Reads what the Settings screen shows about the device: the facts CLAUDE.md asks to be read on
 * the target. Listing the decoders takes a moment, so it is called off the main thread. Nothing
 * read here is stored or sent.
 */
object DeviceFactsReader {
    private const val BYTES_PER_MB = 1024L * 1024L
    private const val VIDEO_PREFIX = "video/"

    fun read(context: Context): DeviceFacts {
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        return DeviceFacts(
            model = listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.joinToString(" "),
            android = Build.VERSION.RELEASE,
            apiLevel = Build.VERSION.SDK_INT,
            totalRamMb = memory.totalMem.takeIf { it > 0 }?.let { it / BYTES_PER_MB },
            memoryClassMb = activityManager.memoryClass,
            lowRam = activityManager.isLowRamDevice,
            display = display(context),
            densityDpi = context.resources.displayMetrics.densityDpi,
            videoDecoders = videoDecoders(),
            appVersion = BuildConfig.VERSION_NAME,
        )
    }

    private fun display(context: Context): DisplayFact? {
        val mode = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.mode ?: return null
        return DisplayFact(width = mode.physicalWidth, height = mode.physicalHeight, refreshRate = mode.refreshRate)
    }

    private fun videoDecoders(): List<DecoderFact> =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder }
            .flatMap { info ->
                info.supportedTypes.filter { it.startsWith(VIDEO_PREFIX, ignoreCase = true) }.map { type -> decoder(info, type) }
            }
            // The device's own hardware first: those are the ones playback prefers.
            .sortedWith(compareBy<DecoderFact> { it.hardware != true }.thenBy { it.codec }.thenBy { it.name })

    private fun decoder(info: MediaCodecInfo, type: String): DecoderFact {
        // A codec can list a type it then refuses to describe; its name is still worth showing.
        val video = try {
            info.getCapabilitiesForType(type).videoCapabilities
        } catch (_: IllegalArgumentException) {
            null
        }
        return DecoderFact(
            codec = type,
            name = info.name,
            maxWidth = video?.supportedWidths?.upper,
            maxHeight = video?.supportedHeights?.upper,
            hardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isHardwareAccelerated else null,
        )
    }
}
