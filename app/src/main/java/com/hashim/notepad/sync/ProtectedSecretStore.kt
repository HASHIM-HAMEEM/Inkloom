package com.hashim.notepad.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Small storage seam for values whose plaintext must not remain in preferences.
 * Implementations must make [write] durable before returning; callers may then
 * delete a legacy plaintext copy in a separate committed operation.
 */
interface ProtectedSecretStore {
    fun read(name: String): ByteArray?
    fun write(name: String, value: ByteArray)
    fun delete(name: String)
}

/** Android production store. The wrapping key never leaves Android Keystore. */
class AndroidKeystoreSecretStore(context: Context) : ProtectedSecretStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun read(name: String): ByteArray? = prefs.getString(name, null)?.let { encoded ->
        val blob = Base64.decode(encoded, Base64.NO_WRAP)
        require(blob.size > IV_BYTES) { "Protected secret is truncated" }
        Cipher.getInstance(TRANSFORMATION).run {
            init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES))
            doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
        }
    }

    override fun write(name: String, value: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, wrappingKey()) }
        val encoded = Base64.encodeToString(cipher.iv + cipher.doFinal(value), Base64.NO_WRAP)
        check(prefs.edit().putString(name, encoded).commit()) {
            "Could not durably store protected secret"
        }
    }

    override fun delete(name: String) {
        check(prefs.edit().remove(name).commit()) { "Could not durably delete protected secret" }
    }

    private fun wrappingKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val PREFS = "notepad.protected-secrets"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "notepad.sync-protected-secrets-v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/** JCE-only seam for host fixtures; it is not evidence of native Keystore protection. */
class JceProtectedSecretStore(
    private val prefs: android.content.SharedPreferences,
    wrappingKey: ByteArray,
) : ProtectedSecretStore {
    private val key = SecretKeySpec(wrappingKey.copyOf(), "AES")

    override fun read(name: String): ByteArray? = prefs.getString(name, null)?.let { encoded ->
        val blob = Base64.decode(encoded, Base64.NO_WRAP)
        require(blob.size > 12) { "Protected secret is truncated" }
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, 12))
            doFinal(blob, 12, blob.size - 12)
        }
    }

    override fun write(name: String, value: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        check(prefs.edit().putString(name, Base64.encodeToString(cipher.iv + cipher.doFinal(value), Base64.NO_WRAP)).commit())
    }

    override fun delete(name: String) {
        check(prefs.edit().remove(name).commit())
    }
}

internal object ProtectedSecretNames {
    const val AUTH_SESSION = "auth.session.v1"
    const val CONTENT_KEY = "sync.content-key.v1"
}
