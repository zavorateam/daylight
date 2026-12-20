package com.example.platform.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class SecureCredentialStoreInstrumentedTest {

    @Test
    fun missingMasterKeyPreservesCiphertextUntilExplicitClear() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureCredentialStore(context)
        val preferences = context.getSharedPreferences("daylight_secure_creds", Context.MODE_PRIVATE)
        val alias = "missing_key_probe"
        val key = "enc_$alias"
        val otherCredentialEntries = preferences.all.keys.filter { it.startsWith("enc_") && it != key }
        assumeTrue("Test requires no other stored credentials", otherCredentialEntries.isEmpty())

        assertTrue(store.clearSecret(alias))
        assertTrue(store.saveSecret(alias, "original-probe-token"))
        val originalCiphertext = checkNotNull(preferences.getString(key, null))

        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            .deleteEntry(MASTER_KEY_ALIAS)

        assertFalse(store.saveSecret(alias, "replacement-probe-token"))
        assertEquals(originalCiphertext, preferences.getString(key, null))
        assertTrue(store.hasSecret(alias))
        assertNull(store.readSecret(alias))

        assertTrue(store.clearSecret(alias))
        assertFalse(store.hasSecret(alias))
        assertTrue(store.saveSecret(alias, "replacement-probe-token"))
        assertEquals("replacement-probe-token", store.readSecret(alias))
        store.clearSecret(alias)
    }

    @Test
    fun clearingLastCredentialDeletesMasterKeyAndAllowsFreshSave() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureCredentialStore(context)
        val preferences = context.getSharedPreferences("daylight_secure_creds", Context.MODE_PRIVATE)
        val alias = "instrumentation_probe"
        val secondaryAlias = "instrumentation_probe_secondary"
        val key = "enc_$alias"
        val otherCredentialEntries = preferences.all.keys.filter {
            it.startsWith("enc_") && it != key && it != "enc_$secondaryAlias"
        }
        assumeTrue("Test requires no other stored credentials so clearing the probe is last-entry removal", otherCredentialEntries.isEmpty())

        store.clearSecret(alias)
        assertTrue(store.clearSecret(secondaryAlias))
        assertTrue(store.isSecureBackendAvailable())
        assertTrue(store.saveSecret(alias, "  non-sensitive-probe-token  "))
        assertTrue(store.saveSecret(secondaryAlias, "secondary-probe-token"))

        assertEquals("non-sensitive-probe-token", store.readSecret(alias))
        assertTrue(store.hasSecret(alias))
        val ciphertext = preferences.getString(key, null)
        assertNotNull(ciphertext)
        assertFalse(checkNotNull(ciphertext).contains("non-sensitive-probe-token"))

        store.clearSecret(secondaryAlias)
        assertTrue(masterKeyExists())

        assertTrue(store.clearSecret(alias))
        assertNull(preferences.getString(key, null))
        assertFalse(store.hasSecret(alias))
        assertFalse(masterKeyExists())

        assertTrue(store.saveSecret(alias, "replacement-probe-token"))
        assertEquals("replacement-probe-token", store.readSecret(alias))
        assertTrue(masterKeyExists())

        assertTrue(store.clearSecret(alias))
        assertFalse(masterKeyExists())
    }

    private fun masterKeyExists(): Boolean = KeyStore.getInstance("AndroidKeyStore").run {
        load(null)
        containsAlias(MASTER_KEY_ALIAS)
    }

    private companion object {
        const val MASTER_KEY_ALIAS = "daylight_clock_master_aes_key"
    }
}
