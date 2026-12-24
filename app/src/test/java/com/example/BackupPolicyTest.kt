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
        assertTrue(context.resources.getXml(R.xml.backup_rules).useXml { it.excludesCredentialPreferences() })
        assertTrue(
            "legacy cloud backup must exclude the Room database containing retained Health Connect rows",
            context.resources.getXml(R.xml.backup_rules).useXml { it.excludesRoomDatabase() }
        )
    }

    @Test
    fun modernBackupRulesExcludeCredentialsFromCloudAndDeviceTransfer() {
        val credentialParents = context.resources.getXml(R.xml.data_extraction_rules)
            .useXml { it.credentialExclusionParents() }
        assertTrue("cloud-backup must exclude device-bound ciphertext", "cloud-backup" in credentialParents)
        assertTrue("device-transfer must exclude device-bound ciphertext", "device-transfer" in credentialParents)

        val databaseParents = context.resources.getXml(R.xml.data_extraction_rules)
            .useXml { it.roomDatabaseExclusionParents() }
        assertTrue("cloud-backup must exclude the Room database containing retained Health Connect rows", "cloud-backup" in databaseParents)
        assertTrue("device-transfer must exclude the Room database containing retained Health Connect rows", "device-transfer" in databaseParents)
    }

    private inline fun <T> XmlResourceParser.useXml(block: (XmlResourceParser) -> T): T =
        try {
            block(this)
        } finally {
            close()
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

    private fun XmlResourceParser.excludesRoomDatabase(): Boolean =
        roomDatabaseExclusionParents().contains("")

    private fun XmlResourceParser.roomDatabaseExclusionParents(): Set<String> {
        val parents = mutableSetOf<String>()
        var currentParent = ""
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> when (name) {
                    "cloud-backup", "device-transfer" -> currentParent = name
                    "exclude" -> {
                        if (getAttributeValue(null, "domain") == "database" &&
                            getAttributeValue(null, "path") == "daylight_clock.db"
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
