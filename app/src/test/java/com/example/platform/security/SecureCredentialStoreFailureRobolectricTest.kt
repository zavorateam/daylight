package com.example.platform.security

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.Proxy
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.Security
import java.security.UnrecoverableKeyException
import java.security.cert.Certificate
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecureCredentialStoreFailureRobolectricTest {

    private lateinit var context: Context
    private lateinit var preferences: SharedPreferences

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        FakeCredentialKeyStore.mode = FakeCredentialKeyStore.Mode.VALID
        FakeCredentialKeyStore.key = SecretKeySpec(TEST_KEY_BYTES, "AES")
        Security.removeProvider(TEST_PROVIDER_NAME)
        assertTrue(Security.insertProviderAt(TestCredentialKeyStoreProvider(), 1) > 0)
    }

    @After
    fun tearDown() {
        Security.removeProvider(TEST_PROVIDER_NAME)
        FakeCredentialKeyStore.mode = FakeCredentialKeyStore.Mode.VALID
        FakeCredentialKeyStore.key = null
    }

    @Test
    fun validLengthGcmTagTamperingIsUnavailableAndCiphertextIsPreserved() {
        val validEnvelope = encryptedEnvelope("stored-token")
        val tamperedBytes = Base64.decode(validEnvelope, Base64.NO_WRAP)
        tamperedBytes[tamperedBytes.lastIndex] = (tamperedBytes.last().toInt() xor 0x01).toByte()
        val tampered = Base64.encodeToString(tamperedBytes, Base64.NO_WRAP)
        putCiphertext(tampered)

        val store = SecureCredentialStore(context)
        assertNull(store.readSecret(ALIAS))
        assertTrue(store.hasSecret(ALIAS))
        assertEquals(tampered, preferences.getString(KEY_HOME_ASSISTANT, null))
        assertFalse(validEnvelope == tampered)
    }

    @Test
    fun invalidatedKeystoreKeyFailsClosedAndPreservesExistingCiphertext() {
        val original = encryptedEnvelope("stored-token")
        putCiphertext(original)
        FakeCredentialKeyStore.mode = FakeCredentialKeyStore.Mode.INVALIDATED

        val store = SecureCredentialStore(context)
        assertNull(store.readSecret(ALIAS))
        assertTrue(store.isSecureBackendAvailable())
        assertFalse(store.saveSecret(ALIAS, "replacement-token"))
        assertTrue(store.hasSecret(ALIAS))
        assertEquals(original, preferences.getString(KEY_HOME_ASSISTANT, null))
    }

    @Test
    fun unavailableKeystoreFailsClosedAndPreservesExistingCiphertext() {
        val original = encryptedEnvelope("stored-token")
        putCiphertext(original)
        FakeCredentialKeyStore.mode = FakeCredentialKeyStore.Mode.UNAVAILABLE

        val store = SecureCredentialStore(context)
        assertNull(store.readSecret(ALIAS))
        assertFalse(store.isSecureBackendAvailable())
        assertFalse(store.saveSecret(ALIAS, "replacement-token"))
        assertTrue(store.hasSecret(ALIAS))
        assertEquals(original, preferences.getString(KEY_HOME_ASSISTANT, null))
    }

    @Test
    fun missingKeystoreAliasWithExistingCiphertextFailsClosedWithoutReplacingKey() {
        val original = encryptedEnvelope("stored-token")
        putCiphertext(original)
        FakeCredentialKeyStore.mode = FakeCredentialKeyStore.Mode.MISSING
        FakeCredentialKeyStore.key = null

        val store = SecureCredentialStore(context)

        assertNull(store.readSecret(ALIAS))
        assertFalse(store.saveSecret(ALIAS, "replacement-token"))
        assertTrue(store.hasSecret(ALIAS))
        assertEquals(original, preferences.getString(KEY_HOME_ASSISTANT, null))
        assertNull("a missing alias must not be regenerated while ciphertext remains", FakeCredentialKeyStore.key)
        assertEquals(FakeCredentialKeyStore.Mode.MISSING, FakeCredentialKeyStore.mode)
    }

    @Test
    fun failedSharedPreferencesCommitPreservesExistingCiphertextOnSaveAndClear() {
        val original = encryptedEnvelope("stored-token")
        putCiphertext(original)
        val failingContext = CommitFailingContext(context)
        val store = SecureCredentialStore(failingContext)

        assertFalse(store.saveSecret(ALIAS, "replacement-token"))
        assertFalse(store.clearSecret(ALIAS))
        assertTrue(store.hasSecret(ALIAS))
        assertEquals(original, preferences.getString(KEY_HOME_ASSISTANT, null))
    }

    private fun encryptedEnvelope(plainText: String): String {
        val iv = ByteArray(12) { (it + 1).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, checkNotNull(FakeCredentialKeyStore.key), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val envelope = ByteArray(1 + iv.size + encrypted.size)
        envelope[0] = iv.size.toByte()
        System.arraycopy(iv, 0, envelope, 1, iv.size)
        System.arraycopy(encrypted, 0, envelope, 1 + iv.size, encrypted.size)
        return Base64.encodeToString(envelope, Base64.NO_WRAP)
    }

    private fun putCiphertext(value: String) {
        assertTrue(preferences.edit().putString(KEY_HOME_ASSISTANT, value).commit())
    }

    private inner class CommitFailingContext(base: Context) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            commitFailingPreferences(super.getSharedPreferences(name, mode))
    }

    private fun commitFailingPreferences(delegate: SharedPreferences): SharedPreferences =
        Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            if (method.name == "edit") {
                commitFailingEditor(delegate.edit())
            } else {
                method.invoke(delegate, *(args ?: emptyArray()))
            }
        } as SharedPreferences

    private fun commitFailingEditor(delegate: SharedPreferences.Editor): SharedPreferences.Editor {
        lateinit var proxy: SharedPreferences.Editor
        proxy = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)
        ) { _, method, args ->
            when (method.name) {
                "commit" -> false
                "apply" -> null
                else -> {
                    val result = method.invoke(delegate, *(args ?: emptyArray()))
                    if (result is SharedPreferences.Editor) proxy else result
                }
            }
        } as SharedPreferences.Editor
        return proxy
    }

    private companion object {
        const val PREFS_NAME = "daylight_secure_creds"
        const val ALIAS = "home_assistant"
        const val KEY_HOME_ASSISTANT = "enc_home_assistant"
        const val TEST_PROVIDER_NAME = "DaylightCredentialStoreTestProvider"
        val TEST_KEY_BYTES = ByteArray(32) { (it * 3 + 7).toByte() }
    }
}

private object FakeCredentialKeyStore {
    enum class Mode { VALID, MISSING, INVALIDATED, UNAVAILABLE }

    @Volatile
    var mode: Mode = Mode.VALID

    @Volatile
    var key: SecretKeySpec? = null
}

@Suppress("DEPRECATION")
private class TestCredentialKeyStoreProvider : Provider(
    "DaylightCredentialStoreTestProvider",
    1.0,
    "Scoped AndroidKeyStore test double for SecureCredentialStore Robolectric tests"
) {
    init {
        put("KeyStore.AndroidKeyStore", TestCredentialKeyStoreSpi::class.java.name)
    }
}

/** Public no-argument SPI implementation required by KeyStore's provider lookup. */
class TestCredentialKeyStoreSpi : KeyStoreSpi() {
    override fun engineGetKey(alias: String?, password: CharArray?): Key? = when (FakeCredentialKeyStore.mode) {
        FakeCredentialKeyStore.Mode.VALID -> FakeCredentialKeyStore.key
        FakeCredentialKeyStore.Mode.MISSING -> null
        FakeCredentialKeyStore.Mode.INVALIDATED -> throw UnrecoverableKeyException("test key invalidated")
        FakeCredentialKeyStore.Mode.UNAVAILABLE -> throw UnrecoverableKeyException("keystore unavailable")
    }

    override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
    override fun engineGetCertificate(alias: String?): Certificate? = null
    override fun engineGetCreationDate(alias: String?): Date? = null
    override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) =
        throw UnsupportedOperationException()
    override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) =
        throw UnsupportedOperationException()
    override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = throw UnsupportedOperationException()
    override fun engineDeleteEntry(alias: String?) = Unit
    override fun engineAliases(): Enumeration<String> = Collections.enumeration(emptyList())
    override fun engineContainsAlias(alias: String?): Boolean = FakeCredentialKeyStore.mode != FakeCredentialKeyStore.Mode.MISSING
    override fun engineSize(): Int = if (FakeCredentialKeyStore.mode == FakeCredentialKeyStore.Mode.MISSING) 0 else 1
    override fun engineIsKeyEntry(alias: String?): Boolean = FakeCredentialKeyStore.mode != FakeCredentialKeyStore.Mode.MISSING
    override fun engineIsCertificateEntry(alias: String?): Boolean = false
    override fun engineGetCertificateAlias(cert: Certificate?): String? = null
    override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit

    override fun engineLoad(stream: InputStream?, password: CharArray?) {
        if (FakeCredentialKeyStore.mode == FakeCredentialKeyStore.Mode.UNAVAILABLE) {
            throw IOException("test keystore unavailable")
        }
    }
}
