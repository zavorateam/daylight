package com.example.platform.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.GeneralSecurityException
import java.security.InvalidAlgorithmParameterException
import java.security.InvalidKeyException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.IllegalBlockSizeException
import javax.crypto.spec.GCMParameterSpec

internal fun normalizeCredentialSecret(secret: String): String = secret.trim()

interface CredentialStorage {
    fun saveSecret(alias: String, secret: String): Boolean
    fun readSecret(alias: String): String?
    fun hasSecret(alias: String): Boolean
    fun clearSecret(alias: String): Boolean
    fun isSecureBackendAvailable(): Boolean
}

/**
 * Encrypts sensitive integration credentials (such as Home Assistant access tokens)
 * using Android Keystore AES-256-GCM before storing ciphertext in app-private SharedPreferences.
 * Never logs credential values or falls back to plaintext storage.
 */
class SecureCredentialStore(context: Context) : CredentialStorage {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun isSecureBackendAvailable(): Boolean = runCatching {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        true
    }.getOrDefault(false)

    override fun saveSecret(alias: String, secret: String): Boolean {
        if (alias.isBlank()) return false
        return synchronized(CREDENTIAL_LOCK) {
            val normalized = normalizeCredentialSecret(secret)
            if (normalized.isEmpty()) {
                return@synchronized clearSecret(alias) && !hasSecret(alias)
            }
            // Do not rotate/delete an existing Keystore key during save. Recovery is explicit:
            // clear the last stored credential first, which removes the now-unreferenced key.
            // If the key is invalidated, encryption fails closed and old ciphertext is preserved.
            runCatching {
                val key = getOrCreateKey()
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val iv = cipher.iv
                require(iv.size == GCM_IV_BYTES) { "Unexpected AES-GCM IV length" }
                val cipherBytes = cipher.doFinal(normalized.toByteArray(Charsets.UTF_8))
                val combined = ByteArray(1 + iv.size + cipherBytes.size)
                combined[0] = iv.size.toByte()
                System.arraycopy(iv, 0, combined, 1, iv.size)
                System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
                val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
                prefs.edit().putString(keyForAlias(alias), encoded).commit()
            }.getOrDefault(false)
        }
    }

    override fun readSecret(alias: String): String? {
        if (alias.isBlank()) return null
        val encoded = try {
            prefs.getString(keyForAlias(alias), null)
        } catch (_: ClassCastException) {
            return null
        } ?: return null
        val combined = try {
            Base64.decode(encoded, Base64.NO_WRAP)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (combined.size < 1 + GCM_IV_BYTES + GCM_TAG_BYTES ||
            (combined[0].toInt() and 0xFF) != GCM_IV_BYTES
        ) {
            return null
        }
        val ivLen = combined[0].toInt() and 0xFF
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)

        // A read must never create a replacement key: doing so would make lost-key ciphertext
        // look like a normal empty credential and could mask the need to reconnect.
        val key = try {
            getExistingKey()
        } catch (_: GeneralSecurityException) {
            return null // Keystore temporarily unavailable: preserve ciphertext for retry.
        } catch (_: Exception) {
            return null
        }
        if (key == null) {
            return null
        }

        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(cipher.doFinal(cipherBytes)))
                .toString()
        } catch (_: AEADBadTagException) {
            null
        } catch (_: BadPaddingException) {
            null
        } catch (_: IllegalBlockSizeException) {
            null
        } catch (_: InvalidKeyException) {
            null
        } catch (_: InvalidAlgorithmParameterException) {
            null
        } catch (_: CharacterCodingException) {
            null
        } catch (_: GeneralSecurityException) {
            null // Do not discard data for an unexpected provider/Keystore failure.
        }
    }

    override fun hasSecret(alias: String): Boolean {
        if (alias.isBlank()) return false
        // Presence means a stored envelope exists, not that it can currently be decrypted.
        // Keep the explicit Clear recovery action available for malformed/non-string values.
        return prefs.contains(keyForAlias(alias))
    }

    override fun clearSecret(alias: String): Boolean {
        if (alias.isBlank()) return false
        return synchronized(CREDENTIAL_LOCK) {
            // Commit removal before considering key deletion. If persistence fails, retain the
            // master key so any ciphertext still on disk remains decryptable.
            if (!prefs.edit().remove(keyForAlias(alias)).commit()) return@synchronized false
            if (prefs.all.keys.none { it.startsWith(CREDENTIAL_ENTRY_PREFIX) }) {
                // Clearing the last envelope makes the shared key unreferenced. KeyStore can be
                // temporarily unavailable; never crash the settings action, and let the next
                // explicit save retry cleanup before generating a replacement key.
                runCatching {
                    KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                        .deleteEntry(KEY_ALIAS)
                }
            }
            true
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val hasStoredCredentials = prefs.all.keys.any { it.startsWith(CREDENTIAL_ENTRY_PREFIX) }
        val existing = try {
            keyStore.getKey(KEY_ALIAS, null)
        } catch (error: Exception) {
            if (hasStoredCredentials) throw error
            // No ciphertext references this key, so an invalidated/unreadable orphan can be
            // removed safely during an explicit credential save.
            keyStore.deleteEntry(KEY_ALIAS)
            null
        }
        if (existing == null && hasStoredCredentials) {
            // Never replace a missing key while ciphertext still exists. The owner must clear
            // the unreadable envelope explicitly before a new credential/key can be created.
            throw GeneralSecurityException("Missing Android Keystore key for stored credential")
        }
        if (existing is SecretKey && hasStoredCredentials) return existing
        if (existing != null) {
            // With no encrypted entries, an orphaned/invalidated key can be safely replaced on
            // this explicit save. Never rotate while any ciphertext may still depend on it.
            require(!hasStoredCredentials) { "Unexpected key type in Android Keystore" }
            keyStore.deleteEntry(KEY_ALIAS)
        }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun getExistingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) ?: return null
        return existing as? SecretKey
            ?: throw GeneralSecurityException("Unexpected key type in Android Keystore")
    }

    private fun keyForAlias(alias: String): String = "enc_${alias.trim().lowercase(Locale.ROOT)}"

    companion object {
        const val ALIAS_HOME_ASSISTANT_TOKEN = "ha_access_token"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "daylight_clock_master_aes_key"
        private const val CREDENTIAL_ENTRY_PREFIX = "enc_"
        private val CREDENTIAL_LOCK = Any()
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
        private const val PREFS_NAME = "daylight_secure_creds"
    }
}
