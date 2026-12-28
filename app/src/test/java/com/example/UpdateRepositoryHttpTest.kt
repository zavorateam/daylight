package com.example

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.feature.update.UpdateCheckResult
import com.example.feature.update.UpdateDistributionChannel
import com.example.feature.update.UpdateNotifier
import com.example.feature.update.UpdateInstallationStateStore
import com.example.feature.update.UpdateRelease
import com.example.feature.update.UpdateRepository
import com.example.feature.update.UpdateAssetDigest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class UpdateRepositoryHttpTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun releasePayload(
        versionCode: Int = 3,
        tag: String = "v0.913.2026",
        releaseId: Int = 9876
    ): String = """
        {
          "id": $releaseId,
          "tag_name": "$tag",
          "html_url": "https://github.com/zavorateam/daylight/releases/tag/$tag",
          "published_at": "2026-12-24T10:00:00Z",
          "draft": false,
          "prerelease": false,
          "body": "Release notes\n- Version code: $versionCode",
          "assets": [{
            "name": "app-release.apk",
            "browser_download_url": "https://github.com/zavorateam/daylight/releases/download/$tag/app-release.apk",
            "size": 1024,
            "digest": "sha256:${"a".repeat(64)}"
          }]
        }
    """.trimIndent()

    private fun fakeClient(code: Int = 200, payload: String = releasePayload(), calls: AtomicInteger): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            calls.incrementAndGet()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code == 200) "OK" else "Failure")
                .body(payload.toResponseBody("application/vnd.github+json".toMediaType()))
                .build()
        }).build()

    private fun preferences() = context.getSharedPreferences("update_http_test", Context.MODE_PRIVATE).also {
        it.edit().clear().commit()
    }

    private fun repository(
        prefs: android.content.SharedPreferences,
        tag: String,
        versionCode: Int = 3,
        releaseId: Int = 9876,
        notificationSender: (Context, UpdateRelease) -> Boolean = { appContext, release ->
            UpdateNotifier.notify(appContext, release)
        }
    ) =
        UpdateRepository(
            context,
            fakeClient(payload = releasePayload(versionCode, tag, releaseId), calls = AtomicInteger()),
            prefs,
            UpdateDistributionChannel.GITHUB_SIDELOAD,
            notificationSender
        )

    private fun preferencesWithFailedCommits(
        delegate: android.content.SharedPreferences
    ): android.content.SharedPreferences = Proxy.newProxyInstance(
        android.content.SharedPreferences::class.java.classLoader,
        arrayOf(android.content.SharedPreferences::class.java)
    ) { _, method, args ->
        if (method.name != "edit") {
            method.invoke(delegate, *(args ?: emptyArray()))
        } else {
            val editor = delegate.edit()
            lateinit var editorProxy: android.content.SharedPreferences.Editor
            editorProxy = Proxy.newProxyInstance(
                android.content.SharedPreferences.Editor::class.java.classLoader,
                arrayOf(android.content.SharedPreferences.Editor::class.java)
            ) { _, editorMethod, editorArgs ->
                if (editorMethod.name == "commit") false
                else {
                    val result = editorMethod.invoke(editor, *(editorArgs ?: emptyArray()))
                    if (editorMethod.returnType == android.content.SharedPreferences.Editor::class.java) editorProxy else result
                }
            } as android.content.SharedPreferences.Editor
            editorProxy
        }
    } as android.content.SharedPreferences

    @Test
    fun updateNotificationsAreOptInAndCanBeDisabledWithoutAffectingChecks() {
        val updatePreferences = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
        updatePreferences.edit().clear().commit()
        assertTrue(!UpdateNotifier.notificationsEnabled(context))
        UpdateNotifier.setNotificationsEnabled(context, true)
        assertTrue(UpdateNotifier.notificationsEnabled(context))
        UpdateNotifier.setNotificationsEnabled(context, false)
        assertTrue(!UpdateNotifier.notificationsEnabled(context))
    }

    @Test
    fun fakeHttpsApiReturnsNumericNewerReleaseAndPersistsNotificationDeduplication() {
        val calls = AtomicInteger()
        val client = fakeClient(calls = calls)
        val prefs = preferences()
        UpdateNotifier.setNotificationsEnabled(context, true)
        val repository = UpdateRepository(context, client, prefs, UpdateDistributionChannel.GITHUB_SIDELOAD)

        val first = repository.check()
        val second = repository.check()

        assertTrue(first is UpdateCheckResult.Available)
        assertTrue(second is UpdateCheckResult.Available)
        assertEquals(2, calls.get())
        val notifications = context.getSystemService(NotificationManager::class.java).activeNotifications
        assertEquals(1, notifications.size)
        assertTrue(
            context.getSystemService(NotificationManager::class.java)
                .getNotificationChannel(UpdateNotifier.CHANNEL_ID) != null
        )
        UpdateNotifier.setNotificationsEnabled(context, false)
    }

    @Test
    fun notificationHistoryDeduplicatesAThenBThenAAcrossRepositoryRecreation() {
        val prefs = preferences()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        UpdateNotifier.setNotificationsEnabled(context, true)
        val delivered = mutableMapOf<String, Int>()
        val sender: (Context, UpdateRelease) -> Boolean = { _, release ->
            delivered[release.tag] = (delivered[release.tag] ?: 0) + 1
            true
        }

        assertTrue(repository(prefs, "v0.913.2026", releaseId = 913, notificationSender = sender).check() is UpdateCheckResult.Available)
        assertTrue(repository(prefs, "v0.914.2026", versionCode = 4, releaseId = 914, notificationSender = sender).check() is UpdateCheckResult.Available)
        assertTrue(repository(prefs, "v0.913.2026", releaseId = 913, notificationSender = sender).check() is UpdateCheckResult.Available)

        assertEquals(setOf("v0.913.2026", "v0.914.2026"), prefs.getStringSet("notified_release_history", emptySet()))
        assertEquals(mapOf("v0.913.2026" to 1, "v0.914.2026" to 1), delivered)
        UpdateNotifier.setNotificationsEnabled(context, false)
    }

    @Test
    fun concurrentRepositoryChecksDeliverSameReleaseOnlyOnce() {
        val prefs = preferences()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        UpdateNotifier.setNotificationsEnabled(context, true)
        val deliveryCount = AtomicInteger()
        val sender: (Context, UpdateRelease) -> Boolean = { _, _ ->
            deliveryCount.incrementAndGet()
            true
        }
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val checks = (1..2).map {
                executor.submit<UpdateCheckResult> {
                    ready.countDown()
                    start.await()
                    repository(prefs, "v0.913.2026", notificationSender = sender).check()
                }
            }
            assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS))
            start.countDown()
            checks.forEach { assertTrue(it.get(10, java.util.concurrent.TimeUnit.SECONDS) is UpdateCheckResult.Available) }

            assertEquals(setOf("v0.913.2026"), prefs.getStringSet("notified_release_history", emptySet()))
            assertEquals(1, deliveryCount.get())
        } finally {
            start.countDown()
            executor.shutdownNow()
            UpdateNotifier.setNotificationsEnabled(context, false)
        }
    }

    @Test
    fun disabledNotificationsDoNotRecordReleaseAndEnablingLaterDeliversIt() {
        val prefs = preferences()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        UpdateNotifier.setNotificationsEnabled(context, false)

        assertTrue(repository(prefs, "v0.913.2026").check() is UpdateCheckResult.Available)
        assertTrue(!prefs.contains("notified_release_history"))
        assertEquals(0, manager.activeNotifications.size)

        UpdateNotifier.setNotificationsEnabled(context, true)
        assertTrue(repository(prefs, "v0.913.2026").check() is UpdateCheckResult.Available)
        assertEquals(setOf("v0.913.2026"), prefs.getStringSet("notified_release_history", emptySet()))
        assertEquals(1, manager.activeNotifications.size)
        UpdateNotifier.setNotificationsEnabled(context, false)
    }

    @Test
    fun corruptNotificationHistoryTypeFailsClosedWithoutNotification() {
        val prefs = preferences()
        prefs.edit().putString("notified_release_history", "corrupt").commit()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        UpdateNotifier.setNotificationsEnabled(context, true)

        assertTrue(repository(prefs, "v0.913.2026").check() is UpdateCheckResult.Available)

        assertEquals("corrupt", prefs.getString("notified_release_history", null))
        assertEquals(0, manager.activeNotifications.size)
        UpdateNotifier.setNotificationsEnabled(context, false)
    }

    @Test
    fun legacySingleTagIsMigratedIntoDurableHistory() {
        val prefs = preferences()
        prefs.edit().putString("last_notified_release", "v0.913.2026").commit()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        UpdateNotifier.setNotificationsEnabled(context, true)

        assertTrue(repository(prefs, "v0.913.2026").check() is UpdateCheckResult.Available)

        assertEquals(setOf("v0.913.2026"), prefs.getStringSet("notified_release_history", emptySet()))
        assertEquals(0, manager.activeNotifications.size)
        UpdateNotifier.setNotificationsEnabled(context, false)
    }

    @Test
    fun failedPreferenceCommitPreventsNotificationDelivery() {
        val prefs = preferences()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        UpdateNotifier.setNotificationsEnabled(context, true)

        assertTrue(repository(preferencesWithFailedCommits(prefs), "v0.913.2026").check() is UpdateCheckResult.Available)

        assertEquals(0, manager.activeNotifications.size)
        assertTrue(!prefs.contains("notified_release_history"))
        UpdateNotifier.setNotificationsEnabled(context, false)
    }

    @Test
    fun rateLimitPersistsBackoffAndSuppressesImmediateDuplicateRequest() {
        val calls = AtomicInteger()
        val client = fakeClient(code = 429, calls = calls)
        val repository = UpdateRepository(context, client, preferences(), UpdateDistributionChannel.GITHUB_SIDELOAD)

        val first = repository.check()
        val second = repository.check()

        assertTrue(first is UpdateCheckResult.Failed)
        assertTrue(second is UpdateCheckResult.Failed)
        assertEquals(1, calls.get())
    }

    @Test
    fun oversizedApiResponseIsRejectedBeforeParsingAndBackedOff() {
        val calls = AtomicInteger()
        val oversized = releasePayload().replace("Release notes", "x".repeat(65 * 1024))
        val repository = UpdateRepository(
            context, fakeClient(payload = oversized, calls = calls), preferences(), UpdateDistributionChannel.GITHUB_SIDELOAD
        )

        val result = repository.check()

        assertTrue(result is UpdateCheckResult.Failed)
        assertEquals(1, calls.get())
    }

    @Test
    fun fakeApkDownloadRejectsUnsignedArtifactAndDeletesPartialFile() {
        val bytes = "not-a-signed-apk".toByteArray()
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(bytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                .build()
        }.build()
        val digestFixture = File(context.cacheDir, "unsigned-apk-digest-fixture")
        digestFixture.writeBytes(bytes)
        val release = UpdateRelease(
            releaseId = 9876L,
            tag = "v0.913.2026",
            versionName = "0.913.2026",
            versionCode = 3L,
            releaseUrl = "https://github.com/zavorateam/daylight/releases/tag/v0.913.2026",
            publishedAt = "2026-12-24T10:00:00Z",
            releaseNotes = "Release notes",
            apkUrl = "https://github.com/zavorateam/daylight/releases/download/v0.913.2026/app-release.apk",
            apkSizeBytes = bytes.size.toLong(),
            apkSha256 = UpdateAssetDigest.sha256(digestFixture)
        )
        val repository = UpdateRepository(context, client, preferences(), UpdateDistributionChannel.GITHUB_SIDELOAD)

        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            repository.download(release)
        }

        assertEquals(1, calls.get())
        val updateDirectory = File(context.filesDir, "updates")
        assertTrue(updateDirectory.listFiles().orEmpty().none { it.name.endsWith(".part") })
        assertTrue(updateDirectory.listFiles().orEmpty().none { it.name == "${release.tag}.apk" })
        digestFixture.delete()
    }

    @Test
    fun downloadCleanupPreservesPendingInstallerApkAndRemovesOtherStaleFiles() {
        val bytes = "not-a-signed-apk".toByteArray()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(bytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                .build()
        }.build()
        val release = UpdateRelease(
            releaseId = 9876L,
            tag = "v0.913.2026",
            versionName = "0.913.2026",
            versionCode = 3L,
            releaseUrl = "https://github.com/zavorateam/daylight/releases/tag/v0.913.2026",
            publishedAt = "2026-12-24T10:00:00Z",
            releaseNotes = "Release notes",
            apkUrl = "https://github.com/zavorateam/daylight/releases/download/v0.913.2026/app-release.apk",
            apkSizeBytes = bytes.size.toLong(),
            apkSha256 = "a".repeat(64)
        )
        val updateDirectory = File(context.filesDir, "updates").apply { mkdirs() }
        val pendingApk = File(updateDirectory, "v0.912.2026.apk").apply { writeText("installer pending") }
        val obsoleteApk = File(updateDirectory, "v0.910.2026.apk").apply { writeText("obsolete") }
        val stalePart = File(updateDirectory, "stale.apk.part").apply { writeText("partial") }
        assertTrue(UpdateInstallationStateStore.recordPending(context, "v0.912.2026", 2L))

        try {
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                UpdateRepository(context, client, preferences(), UpdateDistributionChannel.GITHUB_SIDELOAD).download(release)
            }

            assertTrue("pending APK must remain available to Android Installer", pendingApk.exists())
            assertTrue("obsolete APK should be removed", !obsoleteApk.exists())
            assertTrue("stale partial file should be removed", !stalePart.exists())
        } finally {
            UpdateInstallationStateStore.clearPending(context, "v0.912.2026", 2L)
            updateDirectory.deleteRecursively()
        }
    }

    @Test
    fun samePendingReleaseIsNotRedownloadedOrOverwritten() {
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("replacement".toResponseBody("application/vnd.android.package-archive".toMediaType()))
                .build()
        }.build()
        val release = UpdateRelease(
            releaseId = 9876L,
            tag = "v0.913.2026",
            versionName = "0.913.2026",
            versionCode = 3L,
            releaseUrl = "https://github.com/zavorateam/daylight/releases/tag/v0.913.2026",
            publishedAt = "2026-12-24T10:00:00Z",
            releaseNotes = "Release notes",
            apkUrl = "https://github.com/zavorateam/daylight/releases/download/v0.913.2026/app-release.apk",
            apkSizeBytes = 11L,
            apkSha256 = "a".repeat(64)
        )
        val pendingApk = File(context.filesDir, "updates/${release.tag}.apk").apply {
            parentFile?.mkdirs()
            writeText("pending APK")
        }
        assertTrue(UpdateInstallationStateStore.recordPending(context, release.tag, release.versionCode))

        try {
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                UpdateRepository(context, client, preferences(), UpdateDistributionChannel.GITHUB_SIDELOAD).download(release)
            }

            assertEquals("pending APK", pendingApk.readText())
            assertEquals(0, calls.get())
        } finally {
            UpdateInstallationStateStore.clearPending(context, release.tag, release.versionCode)
            pendingApk.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun malformedPendingMarkerPreventsApkCleanup() {
        val pendingApk = File(context.filesDir, "updates/v0.912.2026.apk").apply {
            parentFile?.mkdirs()
            writeText("possibly pending")
        }
        val obsoleteApk = File(context.filesDir, "updates/v0.910.2026.apk").apply { writeText("obsolete") }
        val stalePart = File(context.filesDir, "updates/stale.apk.part").apply { writeText("partial") }
        val appUpdatePreferences = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
        val repositoryPreferences = preferences()
        appUpdatePreferences.edit()
            .putLong("installation_pending_tag", 2L)
            .putString("installation_pending_version_code", "2")
            .commit()
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("x".toResponseBody("application/vnd.android.package-archive".toMediaType()))
                .build()
        }.build()
        val release = UpdateRelease(
            releaseId = 9877L,
            tag = "v0.914.2026",
            versionName = "0.914.2026",
            versionCode = 4L,
            releaseUrl = "https://github.com/zavorateam/daylight/releases/tag/v0.914.2026",
            publishedAt = "2026-12-24T10:00:00Z",
            releaseNotes = "Release notes",
            apkUrl = "https://github.com/zavorateam/daylight/releases/download/v0.914.2026/app-release.apk",
            apkSizeBytes = 10L,
            apkSha256 = "b".repeat(64)
        )

        try {
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                UpdateRepository(context, client, repositoryPreferences, UpdateDistributionChannel.GITHUB_SIDELOAD).download(release)
            }

            assertTrue(pendingApk.exists())
            assertTrue(obsoleteApk.exists())
            assertTrue(stalePart.exists())
            assertEquals(0, calls.get())
        } finally {
            appUpdatePreferences.edit()
                .remove("installation_pending_tag")
                .remove("installation_pending_version_code")
                .commit()
            repositoryPreferences.edit().clear().commit()
            pendingApk.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun fakeApkDownloadRejectsAssetDigestMismatchBeforeSignatureInspection() {
        val bytes = "tampered-apk-bytes".toByteArray()
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(bytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                .build()
        }.build()
        val release = UpdateRelease(
            releaseId = 9876L,
            tag = "v0.913.2026",
            versionName = "0.913.2026",
            versionCode = 3L,
            releaseUrl = "https://github.com/zavorateam/daylight/releases/tag/v0.913.2026",
            publishedAt = "2026-12-24T10:00:00Z",
            releaseNotes = "Release notes",
            apkUrl = "https://github.com/zavorateam/daylight/releases/download/v0.913.2026/app-release.apk",
            apkSizeBytes = bytes.size.toLong(),
            apkSha256 = "0".repeat(64)
        )
        val repository = UpdateRepository(context, client, preferences(), UpdateDistributionChannel.GITHUB_SIDELOAD)

        val failure = org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            repository.download(release)
        }

        assertTrue(failure.message.orEmpty().contains("SHA-256"))
        assertEquals(1, calls.get())
        val updateDirectory = File(context.filesDir, "updates")
        assertTrue(updateDirectory.listFiles().orEmpty().none { it.name.endsWith(".part") })
        assertTrue(updateDirectory.listFiles().orEmpty().none { it.name == "${release.tag}.apk" })
    }

    @Test
    fun fakeDownloadRejectsRedirectToNonAllowlistedHost() {
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(302)
                .message("Found")
                .header("Location", "https://evil.example/app-release.apk")
                .body(ByteArray(0).toResponseBody())
                .build()
        }.build()
        val release = UpdateRelease(
            releaseId = 9876L,
            tag = "v0.913.2026",
            versionName = "0.913.2026",
            versionCode = 3L,
            releaseUrl = "https://github.com/zavorateam/daylight/releases/tag/v0.913.2026",
            publishedAt = "2026-12-24T10:00:00Z",
            releaseNotes = "Release notes",
            apkUrl = "https://github.com/zavorateam/daylight/releases/download/v0.913.2026/app-release.apk",
            apkSizeBytes = 10L,
            apkSha256 = "a".repeat(64)
        )
        val repository = UpdateRepository(context, client, preferences(), UpdateDistributionChannel.GITHUB_SIDELOAD)

        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            repository.download(release)
        }
        assertEquals(1, calls.get())
    }
}
