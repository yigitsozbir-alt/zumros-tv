package tv.zumros.app.core.playlist

import java.security.MessageDigest

/** File-name-safe stand-ins for source ids, so file names don't reveal a playlist address or account name. */
object SourceNames {
    private const val HASH_BYTES = 8

    fun hash(sourceId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(sourceId.toByteArray())
        return digest.take(HASH_BYTES).joinToString("") { "%02x".format(it) }
    }
}
