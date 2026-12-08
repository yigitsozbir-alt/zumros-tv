package tv.zumros.app.core.playlist

data class Playlist(
    val channels: List<Channel>,
    val epgUrls: List<String>,
    val skippedEntries: Int,
    val truncated: Boolean,
) {
    private val indexByKey: Map<String, Int> =
        HashMap<String, Int>(channels.size * 2).apply {
            channels.forEachIndexed { index, channel -> put(channel.key, index) }
        }

    val size: Int get() = channels.size

    fun indexOfKey(key: String): Int = indexByKey[key] ?: -1
}
