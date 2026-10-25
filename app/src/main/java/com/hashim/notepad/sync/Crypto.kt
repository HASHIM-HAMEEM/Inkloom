package com.hashim.notepad.sync

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end encryption: the server only ever sees AES-256-GCM ciphertext.
 * The key is derived on-device from the user's passphrase (PBKDF2-HMAC-SHA256, 210k rounds);
 * the salt and a key-check blob are shared through `device_keys` so other devices can derive the same key.
 */
object Crypto {
    private const val ITERATIONS = 210_000
    private const val KEY_BITS = 256
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    const val KEY_CHECK_PLAINTEXT = "notepad-key-check-v1"
    private val random = SecureRandom()

    /** Test-only fault-injection seam; production uses [replaceAuthenticatedFile]. */
    internal var installHookForTest: ((File, File) -> Unit)? = null

    fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }

    fun deriveKey(passphrase: CharArray, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(passphrase, salt, ITERATIONS, KEY_BITS)).encoded

    /** IV || ciphertext+tag */
    fun encrypt(key: ByteArray, plain: ByteArray): ByteArray {
        val iv = randomBytes(IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        return iv + cipher.doFinal(plain)
    }

    fun decrypt(key: ByteArray, blob: ByteArray): ByteArray {
        require(blob.size > IV_BYTES) { "ciphertext too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES))
        return cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
    }

    /** Size of [encrypt]'s output for a plaintext of [plainSize] bytes (IV + ciphertext + tag). */
    fun encryptedSize(plainSize: Long): Long = IV_BYTES + plainSize + TAG_BITS / 8

    /**
     * Same IV || ciphertext+tag format as [encrypt], written incrementally so a large file never has to be
     * read into memory as a whole by this code. Used for uploads with a fixed Content-Length.
     */
    fun encryptStream(key: ByteArray, input: InputStream, output: OutputStream) {
        val iv = randomBytes(IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        output.write(iv)
        val buffer = ByteArray(STREAM_CHUNK)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            cipher.update(buffer, 0, n)?.let { if (it.isNotEmpty()) output.write(it) }
        }
        output.write(cipher.doFinal())
    }

    /**
     * Authenticates and streams a download into a private temporary file. The destination is replaced
     * only after GCM authentication succeeds. Replacement never deletes the existing destination first;
     * an injected or filesystem installation failure therefore leaves the prior good file intact.
     */
    fun decryptFile(key: ByteArray, input: File, output: File) {
        val partial = File(output.parentFile ?: error("Output has no parent"), ".${output.name}.${UUID.randomUUID()}.part")
        try {
            input.inputStream().buffered().use { ins ->
                val iv = ByteArray(IV_BYTES).also { DataInputStream(ins).readFully(it) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
                partial.outputStream().buffered().use { out ->
                    val buffer = ByteArray(STREAM_CHUNK)
                    while (true) {
                        val n = ins.read(buffer)
                        if (n < 0) break
                        cipher.update(buffer, 0, n)?.let { if (it.isNotEmpty()) out.write(it) }
                    }
                    // doFinal verifies the authentication tag before any install is attempted.
                    out.write(cipher.doFinal())
                }
            }
            (installHookForTest ?: ::replaceAuthenticatedFile)(partial, output)
        } finally {
            partial.delete()
        }
    }

    private fun replaceAuthenticatedFile(partial: File, output: File) {
        try {
            Files.move(
                partial.toPath(), output.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            return
        } catch (_: AtomicMoveNotSupportedException) {
            // Fall through to the rollback-safe replacement for filesystems without atomic replace.
        } catch (_: UnsupportedOperationException) {
            // Some Android providers report the same capability gap without the NIO exception.
        } catch (failure: Exception) {
            // A failed atomic move leaves the destination untouched by contract; do not attempt a
            // delete/rename sequence that could turn an install failure into data loss.
            throw failure
        }

        val previous = if (output.exists()) {
            File(output.parentFile ?: error("Output has no parent"), ".${output.name}.${UUID.randomUUID()}.previous")
                .also { require(output.renameTo(it)) { "Could not stage existing output ${output.name}" } }
        } else null
        try {
            require(partial.renameTo(output)) { "Could not store decrypted file ${output.name}" }
            previous?.delete()
        } catch (failure: Throwable) {
            output.delete()
            previous?.takeIf { it.exists() }?.renameTo(output)
            throw failure
        }
    }

    private const val STREAM_CHUNK = 64 * 1024

    fun encryptText(key: ByteArray, text: String) = encrypt(key, text.toByteArray(Charsets.UTF_8))
    fun decryptText(key: ByteArray, blob: ByteArray) = String(decrypt(key, blob), Charsets.UTF_8)

    fun keyCheck(key: ByteArray) = encryptText(key, KEY_CHECK_PLAINTEXT)
    fun verifyKey(key: ByteArray, check: ByteArray) = runCatching { decryptText(key, check) == KEY_CHECK_PLAINTEXT }.getOrDefault(false)
}
