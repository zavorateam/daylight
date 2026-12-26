package com.example

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.feature.update.UpdateInstallationStateStore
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateInstallationStateStoreRobolectricTest {
    private lateinit var context: Context
    private lateinit var preferences: SharedPreferences
    private lateinit var updatesDirectory: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        preferences = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        updatesDirectory = File(context.filesDir, "updates")
        updatesDirectory.deleteRecursively()
        assertTrue(updatesDirectory.mkdirs())
    }

    @After
    fun tearDown() {
        preferences.edit().clear().commit()
        updatesDirectory.deleteRecursively()
    }

    @Test
    fun matchingInstalledVersionPersistsOneShotMarkerAndDeletesObsoleteApks() {
        val oldApk = File(updatesDirectory, "v0.912.2026.apk").apply { writeText("old") }
        val partial = File(updatesDirectory, "v0.913.2026.apk.part").apply { writeText("partial") }
        assertTrue(UpdateInstallationStateStore.recordPending(context, "v0.913.2026", 3L))

        assertTrue(UpdateInstallationStateStore.confirmPackageReplaced(context, 3L))

        assertFalse(oldApk.exists())
        assertFalse(partial.exists())
        assertFalse(preferences.contains("installation_pending_tag"))
        assertEquals("v0.913.2026", preferences.getString("installation_confirmed_tag", null))

        // A fresh store access simulates process recreation; consumption is durable and one-shot.
        assertEquals(
            com.example.feature.update.InstalledUpdateMarker(3L, "v0.913.2026"),
            UpdateInstallationStateStore.consumeInstalled(context)
        )
        assertNull(UpdateInstallationStateStore.consumeInstalled(context))
    }

    @Test
    fun startingNewInstallationClearsPreviousOneShotInstalledMarker() {
        assertTrue(UpdateInstallationStateStore.recordPending(context, "v0.912.2026", 2L))
        assertTrue(UpdateInstallationStateStore.confirmPackageReplaced(context, 2L))
        assertEquals("v0.912.2026", preferences.getString("installation_confirmed_tag", null))

        assertTrue(UpdateInstallationStateStore.recordPending(context, "v0.913.2026", 3L))

        assertFalse(preferences.contains("installation_confirmed_tag"))
        assertFalse(preferences.contains("installation_confirmed_version_code"))
        assertEquals("v0.913.2026", preferences.getString("installation_pending_tag", null))
        assertEquals(3L, preferences.getLong("installation_pending_version_code", -1L))
        assertNull(UpdateInstallationStateStore.consumeInstalled(context))
    }

    @Test
    fun mismatchedInstalledVersionPreservesPendingMarkerAndApkFiles() {
        val oldApk = File(updatesDirectory, "v0.913.2026.apk").apply { writeText("pending") }
        assertTrue(UpdateInstallationStateStore.recordPending(context, "v0.913.2026", 3L))

        assertFalse(UpdateInstallationStateStore.confirmPackageReplaced(context, 2L))

        assertTrue(oldApk.exists())
        assertEquals("v0.913.2026", preferences.getString("installation_pending_tag", null))
        assertNull(UpdateInstallationStateStore.consumeInstalled(context))
    }

    @Test
    fun missingOrWrongTypedPendingPreferencesFailClosed() {
        assertFalse(UpdateInstallationStateStore.confirmPackageReplaced(context, 3L))

        preferences.edit()
            .putLong("installation_pending_tag", 3L)
            .putString("installation_pending_version_code", "3")
            .commit()
        assertFalse(UpdateInstallationStateStore.confirmPackageReplaced(context, 3L))
        assertEquals(3L, preferences.getLong("installation_pending_tag", -1L))
        assertEquals("3", preferences.getString("installation_pending_version_code", null))
    }

    @Test
    fun malformedInstalledMarkerIsNotConsumedAsSuccess() {
        preferences.edit()
            .putLong("installation_confirmed_tag", 3L)
            .putString("installation_confirmed_version_code", "3")
            .commit()

        assertNull(UpdateInstallationStateStore.consumeInstalled(context))
        assertTrue(preferences.contains("installation_confirmed_tag"))
    }
}
