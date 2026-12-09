package tv.zumros.app.core.storage

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * One small file encrypted with AES-256-GCM under [key]. In the app the key lives in the
 * Android Keystore, so it never leaves the device's secure hardware and the file is useless
 * anywhere else. [key] returns null, or throws, when the key is unavailable. Blocking: call
 * from an I/O dispatcher.
 */
class SealedFile(
    private val file: File,
    private val key: () -> SecretKey?,
    private val magic: ByteArray,
    private val maxBytes: Long,
) {
    sealed interface Content {
        data object None : Content

        /** It exists but can't be decrypted: the key was reset, or the file is damaged. */
        data object Unreadable : Content

        class Data(val bytes: ByteArray) : Content
    }

    fun read(): Content {
        if (!file.isFile) return Content.None
        return try {
            if (file.length() > maxBytes) return Content.Unreadable
            val secretKey = key() ?: return Content.Unreadable
            Content.Data(decrypt(file.readBytes(), secretKey))
        } catch (e: IOException) {
            Content.Unreadable
        } catch (e: GeneralSecurityException) {
            Content.Unreadable
        } catch (e: ProviderException) {
            Content.Unreadable
        } catch (e: IllegalArgumentException) {
            Content.Unreadable
        }
    }

    /** False when nothing was written; the previous file, if any, is kept. [plain] is zeroed. */
    fun write(plain: ByteArray): Boolean {
        val temp = File(file.path + ".tmp")
        return try {
            if (plain.size > maxBytes) return false
            val secretKey = key() ?: return false
            val sealed = encrypt(plain, secretKey)
            val dir = file.absoluteFile.parentFile
            if (dir != null && !dir.isDirectory && !dir.mkdirs()) return false
            temp.writeBytes(sealed)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (e: IOException) {
            temp.delete()
            false
        } catch (e: GeneralSecurityException) {
            false
        } catch (e: ProviderException) {
            false
        } finally {
            plain.fill(0)
        }
    }

    fun delete() {
        file.delete()
        File(file.path + ".tmp").delete()
    }

    private fun encrypt(plain: ByteArray, secretKey: SecretKey): ByteArray {
        // No IV is passed: the provider picks a random one, as the Android Keystore requires.
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        cipher.updateAAD(magic)
        val sealed = cipher.doFinal(plain)
        val iv = cipher.iv
        return ByteArrayOutputStream(magic.size + 1 + iv.size + sealed.size).apply {
            write(magic)
            write(iv.size)
            write(iv)
            write(sealed)
        }.toByteArray()
    }

    private fun decrypt(bytes: ByteArray, secretKey: SecretKey): ByteArray {
        val header = magic.size + 1
        if (bytes.size < header || !bytes.copyOf(magic.size).contentEquals(magic)) throw IOException("not this file")
        val ivSize = bytes[magic.size].toInt()
        if (ivSize !in MIN_IV_BYTES..MAX_IV_BYTES || bytes.size < header + ivSize + TAG_BYTES) throw IOException("truncated")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BYTES * 8, bytes, header, ivSize))
        cipher.updateAAD(magic)
        return cipher.doFinal(bytes, header + ivSize, bytes.size - header - ivSize)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BYTES = 16
        const val MIN_IV_BYTES = 12
        const val MAX_IV_BYTES = 16
    }
}
