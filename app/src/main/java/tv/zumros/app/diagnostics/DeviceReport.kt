package tv.zumros.app.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.util.Log
import android.view.Display
import tv.zumros.app.core.playback.PlaybackTuning

/**
 * Debug builds only: logs the target-device facts that CLAUDE.md asks to be measured
 * (memory class, video decoders, display modes, document picker). Read them with
 * `adb logcat -s ZumrosDevice`.
 */
object DeviceReport {
    private const val TAG = "ZumrosDevice"

    fun log(context: Context, tuning: PlaybackTuning) {
        log("device=${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}) android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT}")
        logMemory(context)
        logTuning(tuning)
        logDisplay(context)
        logVideoDecoders()
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        log("document_picker_available=${picker.resolveActivity(context.packageManager) != null}")
    }

    fun logTuning(tuning: PlaybackTuning) {
        log(
            "tuning profile=${tuning.profile} buffer_ms=${tuning.minBufferMs}..${tuning.maxBufferMs} " +
                "start_ms=${tuning.bufferForPlaybackMs} rebuffer_ms=${tuning.bufferForPlaybackAfterRebufferMs} " +
                "target_bytes=${tuning.targetBufferBytes}",
        )
    }

    private fun logMemory(context: Context) {
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val memoryInfo = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        log(
            "memory_class_mb=${activityManager.memoryClass} large_memory_class_mb=${activityManager.largeMemoryClass} " +
                "low_ram=${activityManager.isLowRamDevice} total_ram_mb=${memoryInfo.totalMem / (1024 * 1024)}",
        )
    }

    private fun logDisplay(context: Context) {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return
        val mode = display.mode
        log("display_mode=${mode.physicalWidth}x${mode.physicalHeight}@${mode.refreshRate} density_dpi=${context.resources.displayMetrics.densityDpi}")
        display.supportedModes.forEach { log("display_supported_mode=${it.physicalWidth}x${it.physicalHeight}@${it.refreshRate}") }
    }

    private fun logVideoDecoders() {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder }
            .forEach { info ->
                info.supportedTypes.filter { it.startsWith("video/") }.forEach { type -> logDecoder(info, type) }
            }
    }

    private fun logDecoder(info: MediaCodecInfo, type: String) {
        val capabilities = info.getCapabilitiesForType(type)
        val video = capabilities.videoCapabilities
        val hardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isHardwareAccelerated.toString() else "unknown"
        val maxLevel = capabilities.profileLevels.maxByOrNull { it.level }
        log(
            "decoder=${info.name} type=$type hardware=$hardware " +
                "max_size=${video?.supportedWidths?.upper}x${video?.supportedHeights?.upper} " +
                "max_profile_level=${maxLevel?.profile}/${maxLevel?.level} " +
                "tunneling=${capabilities.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_TunneledPlayback)} " +
                "secure=${capabilities.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback)}",
        )
    }

    private fun log(line: String) {
        Log.i(TAG, line)
    }
}
