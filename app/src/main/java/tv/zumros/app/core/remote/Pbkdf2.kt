package tv.zumros.app.core.remote

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * PBKDF2-HMAC-SHA256 over the password's UTF-8 bytes, written out rather than taken from
 * `SecretKeyFactory`: providers differ in how they turn a `char[]` password into bytes, and
 * the admin panel's Web Crypto must derive the very same key (`docs/api.md` §2.1).
 */
internal object Pbkdf2 {
    const val ITERATIONS = 600_000
    const val KEY_BYTES = 32
    const val SALT_BYTES = 16

    fun sha256(password: ByteArray, salt: ByteArray, iterations: Int, length: Int = KEY_BYTES): ByteArray {
        require(password.isNotEmpty() && iterations > 0 && length > 0)
        val mac = Mac.getInstance(HMAC)
        mac.init(SecretKeySpec(password, HMAC))
        val blockSize = mac.macLength
        val out = ByteArray(length)
        val u = ByteArray(blockSize)
        val t = ByteArray(blockSize)
        var block = 1
        var written = 0
        while (written < length) {
            mac.update(salt)
            mac.update(byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte()))
            mac.doFinal(u, 0)
            u.copyInto(t)
            repeat(iterations - 1) {
                mac.update(u)
                mac.doFinal(u, 0)
                for (i in 0 until blockSize) t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
            }
            val count = minOf(blockSize, length - written)
            t.copyInto(out, written, 0, count)
            written += count
            block++
        }
        u.fill(0)
        t.fill(0)
        return out
    }

    private const val HMAC = "HmacSHA256"
}
