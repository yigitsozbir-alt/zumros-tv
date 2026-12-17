package tv.zumros.app.core.playlist

data class Channel(
    val key: String,
    val number: Int,
    val name: String,
    val group: String?,
    val logoUrl: String?,
    val streamUrl: String,
    val tvgId: String?,
    val tvgName: String?,
    val userAgent: String?,
    val referrer: String?,
    val drmProtected: Boolean,
    /** The playlist's own channel number (`tvg-chno`), if it supplies a valid one. */
    val chno: Int? = null,
    /** The token service that signs [streamUrl] before it plays (`zumros-token-url`), if any. */
    val tokenUrl: String? = null,
)
