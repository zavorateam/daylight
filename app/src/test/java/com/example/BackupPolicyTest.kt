package com.example

import android.content.Context
import android.content.res.XmlResourceParser
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupPolicyTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun legacyBackupRulesExcludeDeviceBoundCredentialCiphertext() {
        val parser = context.resources.getXml(R.xml.backup_rules)
        try {
            assertTrue(parser.excludesCredentialPreferences())
        } finally {
            parser.close()
        }
    }

    @Test
    fun modernBackupRulesExcludeCredentialsFromCloudAndDeviceTransfer() {
        val parser = context.resources.getXml(R.xml.data_extraction_rules)
        try {
            val excludedParents = parser.credentialExclusionParents()
            assertTrue("cloud-backup must exclude device-bound ciphertext", "cloud-backup" in excludedParents)
            assertTrue("device-transfer must exclude device-bound ciphertext", "device-transfer" in excludedParents)
        } finally {
            parser.close()
        }
    }

    private fun XmlResourceParser.excludesCredentialPreferences(): Boolean =
        credentialExclusionParents().contains("")

    private fun XmlResourceParser.credentialExclusionParents(): Set<String> {
        val parents = mutableSetOf<String>()
        var currentParent = ""
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> when (name) {
                    "cloud-backup", "device-transfer" -> currentParent = name
                    "exclude" -> {
                        if (getAttributeValue(null, "domain") == "sharedpref" &&
                            getAttributeValue(null, "path") == "daylight_secure_creds.xml"
                        ) {
                            parents += currentParent
                        }
                    }
                }
                XmlPullParser.END_TAG -> if (name == "cloud-backup" || name == "device-transfer") {
                    currentParent = ""
                }
            }
            next()
        }
        return parents
    }
}
