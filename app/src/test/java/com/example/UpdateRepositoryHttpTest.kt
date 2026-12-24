package com.example

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.feature.update.UpdateCheckResult
import com.example.feature.update.UpdateDistributionChannel
import com.example.feature.update.UpdateNotifier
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
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class UpdateRepositoryHttpTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun releasePayload(versionCode: Int = 3): String = """
        {
          "id": 9876,
          "tag_name": "v0.913.2026",
          "html_url": "https://github.com/zavorateam/daylight/releases/tag/v0.913.2026",
          "published_at": "2026-12-24T10:00:00Z",
          "draft": false,
          "prerelease": false,
          "body": "Release notes\n- Version code: $versionCode",
          "assets": [{
            "name": "app-release.apk",
            "browser_download_url": "https://github.com/zavorateam/daylight/releases/download/v0.913.2026/app-release.apk",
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
