package tv.zumros.app.core.playback

/** Stable: hardware decoders keep their platform order, ahead of every software decoder. */
fun <T> hardwareFirst(decoders: List<T>, isHardwareAccelerated: (T) -> Boolean): List<T> =
    decoders.sortedBy { if (isHardwareAccelerated(it)) 0 else 1 }
