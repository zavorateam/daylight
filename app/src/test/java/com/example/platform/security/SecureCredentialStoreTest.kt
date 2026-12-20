package com.example.platform.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecureCredentialStoreTest {

    private lateinit var context: Context
    private lateinit var store: SecureCredentialStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        store = SecureCredentialStore(context)
    }

    @Test
    fun plaintextOrMalformedPreferenceIsNeverReturnedAsCredential() {
        putStoredValue("home_assistant", "plaintext-token-value")

        assertNull(store.readSecret("home_assistant"))
        assertTrue(store.hasSecret("home_assistant"))
        assertEqualsStoredValue("home_assistant", "plaintext-token-value")
    }

    @Test
    fun malformedBase64IsUnavailableButPreservedForExplicitRecovery() {
        putStoredValue("home_assistant", "%%%not-base64%%")

        assertNull(store.readSecret("home_assistant"))
        assertTrue(store.hasSecret("home_assistant"))
        assertEqualsStoredValue("home_assistant", "%%%not-base64%%")
    }

    @Test
    fun truncatedOrInvalidGcmEnvelopeIsUnavailableButNotDeleted() {
        val malformedEnvelope = android.util.Base64.encodeToString(
            byteArrayOf(12, 1, 2, 3),
            android.util.Base64.NO_WRAP
        )
        putStoredValue("home_assistant", malformedEnvelope)

        assertNull(store.readSecret("home_assistant"))
        assertTrue(store.hasSecret("home_assistant"))
        assertEqualsStoredValue("home_assistant", malformedEnvelope)
    }

    @Test
    fun nonStringPreferenceValueRemainsClearableAndUnavailableForRead() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt("enc_home_assistant", 42)
            .commit()

        assertNull(store.readSecret("home_assistant"))
        assertTrue(store.hasSecret("home_assistant"))

        assertTrue(store.clearSecret("home_assistant"))
        assertFalse(store.hasSecret("home_assistant"))
    }

    @Test
    fun blankAliasIsRejectedWithoutWritingAnyCredential() {
        assertFalse(store.saveSecret("  ", "token"))
        assertFalse(store.hasSecret("  "))
    }

    @Test
    fun whitespaceOnlySecretClearsPreviouslyStoredCredential() {
        putStoredValue("home_assistant", "previous-ciphertext")

        assertTrue(store.saveSecret("home_assistant", " \t\n "))
        assertNull(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString("enc_home_assistant", null)
        )
    }

    @Test
    fun credentialNormalizationTrimsLeadingAndTrailingWhitespace() {
        assertTrue(normalizeCredentialSecret("  pasted-ha-token\n\t") == "pasted-ha-token")
    }

    private fun putStoredValue(alias: String, value: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("enc_${alias.trim().lowercase()}", value)
            .commit()
    }

    private fun assertEqualsStoredValue(alias: String, expected: String) {
        assertTrue(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString("enc_${alias.trim().lowercase()}", null) == expected
        )
    }

    private companion object {
        const val PREFS_NAME = "daylight_secure_creds"
    }
}
