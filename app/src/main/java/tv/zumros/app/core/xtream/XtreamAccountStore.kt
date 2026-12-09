package tv.zumros.app.core.xtream

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

sealed interface StoredAccount {
    data object None : StoredAccount

    /** A saved account that can't be decrypted or decoded; the user has to sign in again. */
    data object Unreadable : StoredAccount

    data class Available(val account: XtreamAccount) : StoredAccount
}

/**
 * Keeps one Xtream sign-in in [file], encrypted with AES-256-GCM under [key]. In the app the key
 * lives in the Android Keystore, so it never leaves the device's secure hardware and the file is
 * useless anywhere else. [key] returns null, or throws, when the key is unavailable.
 */
class XtreamAccountStore(
    private val file: File,
    private val key: () -> SecretKey?,
    private val io: CoroutineDispatcher,
) {
    suspend fun load(): StoredAccount = withContext(io) {
        if (!file.isFile) return@withContext StoredAccount.None
        try {
            if (file.length() > MAX_FILE_BYTES) return@withContext StoredAccount.Unreadable
            val secretKey = key() ?: return@withContext StoredAccount.Unreadable
            decode(decrypt(file.readBytes(), secretKey))
        } catch (e: IOException) {
            StoredAccount.Unreadable
        } catch (e: GeneralSecurityException) {
            StoredAccount.Unreadable
        } catch (e: ProviderException) {
            StoredAccount.Unreadable
        } catch (e: IllegalArgumentException) {
            StoredAccount.Unreadable
        }
    }

    /** False when the account could not be stored; the previous one, if any, is kept. */
    suspend fun save(account: XtreamAccount): Boolean = withContext(io) {
        val temp = File(file.path + ".tmp")
        try {
            val secretKey = key() ?: return@withContext false
            val sealed = encrypt(encode(account), secretKey)
            val dir = file.absoluteFile.parentFile
            if (dir != null && !dir.isDirectory && !dir.mkdirs()) return@withContext false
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
        }
    }

    suspend fun clear() {
        withContext(io) { file.delete() }
    }

    private fun encrypt(plain: ByteArray, secretKey: SecretKey): ByteArray {
        try {
            // No IV is passed: the provider picks a random one, as the Android Keystore requires.
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            cipher.updateAAD(MAGIC)
            val sealed = cipher.doFinal(plain)
            val iv = cipher.iv
            return ByteArrayOutputStream(MAGIC.size + 1 + iv.size + sealed.size).apply {
                write(MAGIC)
                write(iv.size)
                write(iv)
                write(sealed)
            }.toByteArray()
        } finally {
            plain.fill(0)
        }
    }

    private fun decrypt(bytes: ByteArray, secretKey: SecretKey): ByteArray {
        val header = MAGIC.size + 1
        if (bytes.size < header || !bytes.copyOf(MAGIC.size).contentEquals(MAGIC)) throw IOException("not an account file")
        val ivSize = bytes[MAGIC.size].toInt()
        if (ivSize !in MIN_IV_BYTES..MAX_IV_BYTES || bytes.size < header + ivSize + TAG_BYTES) {
            throw IOException("truncated account file")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BYTES * 8, bytes, header, ivSize))
        cipher.updateAAD(MAGIC)
        return cipher.doFinal(bytes, header + ivSize, bytes.size - header - ivSize)
    }

    private fun encode(account: XtreamAccount): ByteArray = ByteArrayOutputStream().also { buffer ->
        DataOutputStream(buffer).use {
            it.writeUTF(account.server)
            it.writeUTF(account.username)
            it.writeUTF(account.password)
            it.writeUTF(account.output.name)
            it.writeUTF(account.alternateOutput?.name.orEmpty())
        }
    }.toByteArray()

    private fun decode(plain: ByteArray): StoredAccount = try {
        DataInputStream(ByteArrayInputStream(plain)).use {
            val server = it.readUTF()
            val username = it.readUTF()
            val password = it.readUTF()
            val outputName = it.readUTF()
            val output = XtreamOutput.entries.firstOrNull { entry -> entry.name == outputName } ?: XtreamOutput.TS
            // Files written before the alternate format existed end after the output.
            val alternateName = if (it.available() > 0) it.readUTF() else ""
            val alternate = XtreamOutput.entries.firstOrNull { entry -> entry.name == alternateName }
            when (val valid = XtreamAccount.validate(server, username, password)) {
                is XtreamValidation.Valid ->
                    StoredAccount.Available(valid.account.copy(output = output, alternateOutput = alternate))
                is XtreamValidation.Invalid -> StoredAccount.Unreadable
            }
        }
    } finally {
        plain.fill(0)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BYTES = 16
        const val MIN_IV_BYTES = 12
        const val MAX_IV_BYTES = 16
        const val MAX_FILE_BYTES = 4_096L
        val MAGIC = byteArrayOf('Z'.code.toByte(), 'X'.code.toByte(), 'A'.code.toByte(), 1)
    }
}
