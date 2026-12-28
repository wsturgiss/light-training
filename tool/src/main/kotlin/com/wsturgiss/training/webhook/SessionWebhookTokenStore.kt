package com.wsturgiss.training.webhook

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the webhook's bearer token encrypted at rest.
 *
 * The token is encrypted with AES-GCM under a key generated inside the Android Keystore. The key
 * material never leaves the Keystore (on the LP3 it is hardware-backed where available), so the
 * file this writes is useless anywhere but this install on this phone.
 *
 * Kept out of backups twice over:
 * - The file lives in the tool's private files dir, not under the Tool Manager shared directory
 *   that LightOS backs up (see PERSISTENCE.md) -- so a LightOS backup never sees it.
 * - The generated manifest doesn't set `allowBackup`, and tools can't, so Android's own app
 *   backup could in principle copy this file. It would copy only ciphertext; the Keystore key is
 *   never backed up, so a restored copy can't be decrypted and reads as "no token".
 *
 * Not in DataStore with the URL for the same reason: DataStore is a single file, and the token
 * should never sit in plaintext in anything that might be copied.
 */
internal class SessionWebhookTokenStore(private val file: File) {

    /** The stored token, or null if none is set or it can't be decrypted (e.g. after a restore
     * onto a new device, where the Keystore key doesn't exist). */
    fun read(): String? {
        if (!file.isFile) return null
        return try {
            val bytes = file.readBytes()
            if (bytes.size <= IV_BYTES) return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, existingKey() ?: return null, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            // Deliberately not logging e.message: never risk anything token-derived in logcat.
            Log.w(TAG, "Stored webhook token could not be decrypted; treating it as unset")
            null
        }
    }

    /** Stores [token], or deletes the stored one when [token] is null or blank. */
    fun write(token: String?) {
        if (token.isNullOrBlank()) {
            file.delete()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: generateKey())
        val encrypted = cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        file.parentFile?.mkdirs()
        val scratch = File(file.parentFile, "${file.name}.partial")
        scratch.writeBytes(encrypted)
        if (!scratch.renameTo(file)) {
            scratch.delete()
            error("could not store webhook token")
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }

    private fun existingKey(): SecretKey? = keyStore().getKey(KEY_ALIAS, null) as? SecretKey

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        private const val TAG = "SessionWebhook"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "session_webhook_token"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BITS = 256
        private const val TAG_BITS = 128
        private const val IV_BYTES = 12

        /** Outside `LightFileProvider.SHARED_DIR`, so LightOS backups never list it. */
        fun inPrivateFiles(filesDir: File): SessionWebhookTokenStore =
            SessionWebhookTokenStore(File(File(filesDir, "session-webhook"), "token.bin"))
    }
}
