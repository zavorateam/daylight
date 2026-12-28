package com.example

import com.example.feature.update.UpdateCheckResult
import com.example.feature.update.BoundedApkCopy
import com.example.feature.update.UpdateDistributionChannel
import com.example.feature.update.UpdateDistributionPolicy
import com.example.feature.update.UpdateNotificationDeduplication
import com.example.feature.update.UpdateReleaseMetadata
import com.example.feature.update.UpdateRepository
import com.example.feature.update.UpdateSignerFingerprint
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateReleaseMetadataTest {
    private fun payload(
        versionCodeLine: String = "- Version code: 12",
        tag: String = "v0.912.2026",
        url: String = "https://github.com/zavorateam/daylight/releases/tag/v0.912.2026",
        apkUrl: String = "https://github.com/zavorateam/daylight/releases/download/v0.912.2026/app-release.apk",
        size: Long = 1024L,
        digest: String? = "sha256:" + "a".repeat(64),
        assets: JSONArray = JSONArray()
            .put(JSONObject().put("name", "app-release.apk").put("browser_download_url", apkUrl).put("size", size).apply {
                if (digest != null) put("digest", digest)
            })
    ): String = JSONObject()
        .put("id", 456L)
        .put("tag_name", tag)
        .put("html_url", url)
        .put("published_at", "2026-12-24T10:00:00Z")
        .put("draft", false)
        .put("prerelease", false)
        .put("body", "Release notes\n$versionCodeLine")
        .put("assets", assets)
        .toString()

    @Test
    fun parsesNewerReleaseUsingNumericVersionCodeAndBoundedApkMetadata() {
        val result = UpdateReleaseMetadata.parse(
            payload(versionCodeLine = "- Version code: 12"),
            "ru.zavorateam.daylightclock.vkmpzq",
            installedVersionCode = 11L
        )
        assertTrue(result is UpdateCheckResult.Available)
        val release = (result as UpdateCheckResult.Available).release
        assertEquals(12L, release.versionCode)
        assertEquals("0.912.2026", release.versionName)
        assertEquals(1024L, release.apkSizeBytes)
        assertEquals("a".repeat(64), release.apkSha256)
    }

    @Test
    fun parsesVersionCodeFromReleaseNotesMarkdownInlineCode() {
        val result = UpdateReleaseMetadata.parse(
            payload(versionCodeLine = "- Version code: `12`"),
            "ru.zavorateam.daylightclock.vkmpzq",
            installedVersionCode = 11L
        )
        assertTrue(result is UpdateCheckResult.Available)
    }

    @Test
    fun reportsUpToDateForEqualOrLowerNumericVersionCode() {
        assertEquals(
            UpdateCheckResult.UpToDate,
            UpdateReleaseMetadata.parse(payload(), "ru.zavorateam.daylightclock.vkmpzq", 12L)
        )
        assertEquals(
            UpdateCheckResult.UpToDate,
            UpdateReleaseMetadata.parse(payload(versionCodeLine = "Version code: 9"), "ru.zavorateam.daylightclock.vkmpzq", 10L)
        )
        val lexicallyLowerTagWithHigherCode = UpdateReleaseMetadata.parse(
            payload(
                versionCodeLine = "Version code: 13",
                tag = "v0.10.2026",
                url = "https://github.com/zavorateam/daylight/releases/tag/v0.10.2026",
                apkUrl = "https://github.com/zavorateam/daylight/releases/download/v0.10.2026/app-release.apk"
            ),
            "ru.zavorateam.daylightclock.vkmpzq",
            12L
        )
        assertTrue(lexicallyLowerTagWithHigherCode is UpdateCheckResult.Available)
    }

    @Test
    fun rejectsWrongPackageTagUrlAndMissingVersionCode() {
        val wrongPackage = UpdateReleaseMetadata.parse(payload(), "com.example.other", 1L)
        val wrongTag = UpdateReleaseMetadata.parse(payload(tag = "v0.912-beta"), "ru.zavorateam.daylightclock.vkmpzq", 1L)
        val wrongUrl = UpdateReleaseMetadata.parse(payload(url = "https://example.com/release"), "ru.zavorateam.daylightclock.vkmpzq", 1L)
        val missingVersion = UpdateReleaseMetadata.parse(payload(versionCodeLine = "Version: 12"), "ru.zavorateam.daylightclock.vkmpzq", 1L)
        val duplicateVersion = UpdateReleaseMetadata.parse(
            payload(versionCodeLine = "Version code: 12\n- Version code: 13"),
            "ru.zavorateam.daylightclock.vkmpzq", 1L
        )
        val oversizedNotes = UpdateReleaseMetadata.parse(
            payload(versionCodeLine = "Version code: 12\n${"x".repeat(33_000)}"),
            "ru.zavorateam.daylightclock.vkmpzq", 1L
        )
        assertTrue(wrongPackage is UpdateCheckResult.Failed)
        assertTrue(wrongTag is UpdateCheckResult.Failed)
        assertTrue(wrongUrl is UpdateCheckResult.Failed)
        assertTrue(missingVersion is UpdateCheckResult.Failed)
        assertTrue(duplicateVersion is UpdateCheckResult.Failed)
        assertTrue(oversizedNotes is UpdateCheckResult.Failed)
    }

    @Test
    fun rejectsUntrustedDownloadHostsAndOversizedAssets() {
        val foreignHost = UpdateReleaseMetadata.parse(
            payload(apkUrl = "https://attacker.example/app-release.apk"),
            "ru.zavorateam.daylightclock.vkmpzq", 1L
        )
        val oversized = UpdateReleaseMetadata.parse(
            payload(size = 150L * 1024L * 1024L + 1L),
            "ru.zavorateam.daylightclock.vkmpzq", 1L
        )
        assertTrue(foreignHost is UpdateCheckResult.Failed)
        assertTrue(oversized is UpdateCheckResult.Failed)
    }

    @Test
    fun rejectsMissingApkAndMalformedJson() {
        val missingApk = UpdateReleaseMetadata.parse(
            payload(assets = JSONArray()), "ru.zavorateam.daylightclock.vkmpzq", 1L
        )
        val malformed = UpdateReleaseMetadata.parse("{", "ru.zavorateam.daylightclock.vkmpzq", 1L)
        assertTrue(missingApk is UpdateCheckResult.Failed)
        assertTrue(malformed is UpdateCheckResult.Failed)
    }

    @Test
    fun rejectsMissingMalformedOrWrongDigestAlgorithm() {
        val missing = UpdateReleaseMetadata.parse(
            payload(digest = null), "ru.zavorateam.daylightclock.vkmpzq", 1L
        )
        val malformed = UpdateReleaseMetadata.parse(
            payload(digest = "sha256:1234"), "ru.zavorateam.daylightclock.vkmpzq", 1L
        )
        val wrongAlgorithm = UpdateReleaseMetadata.parse(
            payload(digest = "sha1:" + "a".repeat(64)), "ru.zavorateam.daylightclock.vkmpzq", 1L
        )
        assertTrue(missing is UpdateCheckResult.Failed)
        assertTrue(malformed is UpdateCheckResult.Failed)
        assertTrue(wrongAlgorithm is UpdateCheckResult.Failed)
    }

    @Test
    fun notificationDeduplicationAllowsOnlyNewNonBlankReleaseTags() {
        assertTrue(UpdateNotificationDeduplication.shouldNotify(null, "v0.912.2026"))
        assertTrue(UpdateNotificationDeduplication.shouldNotify("v0.911.2026", "v0.912.2026"))
        assertFalse(UpdateNotificationDeduplication.shouldNotify("v0.912.2026", "v0.912.2026"))
        assertFalse(UpdateNotificationDeduplication.shouldNotify(null, ""))
    }

    @Test
    fun distributionRoutingUsesPlayInstallerIdentityOnly() {
        assertEquals(UpdateDistributionChannel.GOOGLE_PLAY, UpdateDistributionPolicy.channelFor("com.android.vending"))
        assertEquals(UpdateDistributionChannel.GITHUB_SIDELOAD, UpdateDistributionPolicy.channelFor("com.android.packageinstaller"))
        assertEquals(UpdateDistributionChannel.GITHUB_SIDELOAD, UpdateDistributionPolicy.channelFor(null))
    }

    @Test
    fun signerFingerprintRequiresExactWellFormedSha256Match() {
        val trusted = "A".repeat(64)
        assertTrue(UpdateSignerFingerprint.matches(trusted.lowercase(), trusted))
        assertFalse(UpdateSignerFingerprint.matches("B".repeat(64), trusted))
        assertFalse(UpdateSignerFingerprint.matches("not-a-fingerprint", trusted))
        assertFalse(UpdateSignerFingerprint.matches(trusted, ""))
    }

    @Test
    fun boundedDownloadCopyAcceptsExactSizeAndRejectsTruncatedOrOversizedBodies() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val output = ByteArrayOutputStream()
        assertEquals(4L, BoundedApkCopy.copy(ByteArrayInputStream(bytes), output, 4L))
        assertTrue(bytes.contentEquals(output.toByteArray()))

        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            BoundedApkCopy.copy(ByteArrayInputStream(byteArrayOf(1, 2, 3)), ByteArrayOutputStream(), 2L)
        }
        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            BoundedApkCopy.copy(ByteArrayInputStream(byteArrayOf(1, 2)), ByteArrayOutputStream(), 3L)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            BoundedApkCopy.copy(ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), UpdateRepository.MAX_APK_BYTES + 1L)
        }
    }
}
