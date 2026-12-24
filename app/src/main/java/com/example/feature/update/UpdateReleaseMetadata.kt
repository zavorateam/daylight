package com.example.feature.update

import com.example.BuildConfig
import org.json.JSONException
import org.json.JSONObject

internal data class UpdateRelease(
    val releaseId: Long,
    val tag: String,
    val versionName: String,
    val versionCode: Long,
    val releaseUrl: String,
    val publishedAt: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val apkSha256: String
)

internal sealed interface UpdateCheckResult {
    data class Available(val release: UpdateRelease) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data class Failed(val reason: String) : UpdateCheckResult
}

/** Distribution policy is deliberately replaceable when a Play build is introduced. */
internal enum class UpdateDistributionChannel {
    GITHUB_SIDELOAD,
    GOOGLE_PLAY
}

internal object UpdateReleaseMetadata {
    private const val EXPECTED_REPOSITORY = "zavorateam/daylight"
    private const val RELEASE_BASE = "https://github.com/$EXPECTED_REPOSITORY/releases/tag/"
    private const val MAX_NOTES_CHARS = 32_768
    private const val MAX_ASSETS = 32

    fun compare(installedVersionCode: Long, availableVersionCode: Long): Int =
        availableVersionCode.compareTo(installedVersionCode)

    fun parse(
        json: String,
        installedPackageId: String,
        installedVersionCode: Long
    ): UpdateCheckResult {
        if (installedPackageId != BuildConfig.APPLICATION_ID) {
            return UpdateCheckResult.Failed("This distribution channel does not match the installed app")
        }
        return try {
            val root = JSONObject(json)
            val tag = root.optString("tag_name")
            if (!tag.matches(Regex("v[0-9]+(?:\\.[0-9]+){1,3}")) ||
                root.optBoolean("draft", true) || root.optBoolean("prerelease", true)
            ) return UpdateCheckResult.Failed("GitHub release metadata is not a published stable release")

            val expectedUrl = RELEASE_BASE + tag
            if (root.optString("html_url") != expectedUrl) {
                return UpdateCheckResult.Failed("Release URL does not match the configured repository")
            }
            val versionCodeMatches = Regex("""(?im)^\s*(?:[-*]\s*)?(?:version\s*code|versionCode)\s*:\s*`?([0-9]+)`?\s*$""")
                .findAll(root.optString("body")).toList()
            if (versionCodeMatches.size != 1) {
                return UpdateCheckResult.Failed("Release versionCode is missing, duplicated or invalid")
            }
            val versionCode = versionCodeMatches.single().groupValues.getOrNull(1)?.toLongOrNull()
                ?: return UpdateCheckResult.Failed("Release versionCode is missing or invalid")
            if (versionCode <= 0L) return UpdateCheckResult.Failed("Release versionCode is invalid")
            val releaseId = root.optLong("id", 0L)
            val publishedAt = root.optString("published_at")
            if (releaseId <= 0L || publishedAt.isBlank()) {
                return UpdateCheckResult.Failed("Release metadata is incomplete")
            }
            val notes = root.optString("body")
            if (notes.length > MAX_NOTES_CHARS) return UpdateCheckResult.Failed("Release notes exceed the size limit")
            val assets = root.optJSONArray("assets")
                ?: return UpdateCheckResult.Failed("Release APK asset is missing")
            if (assets.length() > MAX_ASSETS) return UpdateCheckResult.Failed("Release contains too many assets")
            val apk = (0 until assets.length()).asSequence()
                .mapNotNull { assets.optJSONObject(it) }
                .firstOrNull { it.optString("name") == "app-release.apk" }
                ?: return UpdateCheckResult.Failed("Release APK asset is missing")
            val apkUrl = apk.optString("browser_download_url")
            val expectedApkUrl = "https://github.com/$EXPECTED_REPOSITORY/releases/download/$tag/app-release.apk"
            if (apkUrl != expectedApkUrl) {
                return UpdateCheckResult.Failed("Release APK URL is outside the configured HTTPS repository")
            }
            val size = apk.optLong("size", -1L)
            if (size !in 1L..(150L * 1024L * 1024L)) {
                return UpdateCheckResult.Failed("Release APK size is invalid or exceeds the download limit")
            }
            val digest = apk.optString("digest")
            if (!digest.matches(Regex("(?i)^sha256:[0-9a-f]{64}$"))) {
                return UpdateCheckResult.Failed("Release APK SHA-256 digest is missing or invalid")
            }
            val versionName = tag.removePrefix("v")
            if (compare(installedVersionCode, versionCode) <= 0) UpdateCheckResult.UpToDate
            else UpdateCheckResult.Available(
                UpdateRelease(
                    releaseId,
                    tag,
                    versionName,
                    versionCode,
                    expectedUrl,
                    publishedAt,
                    notes,
                    apkUrl,
                    size,
                    digest.substringAfter(':').lowercase()
                )
            )
        } catch (_: JSONException) {
            UpdateCheckResult.Failed("GitHub returned invalid release metadata")
        } catch (_: RuntimeException) {
            UpdateCheckResult.Failed("GitHub release metadata could not be parsed")
        }
    }
}

internal object UpdateNotificationDeduplication {
    fun shouldNotify(lastNotifiedTag: String?, availableTag: String): Boolean =
        availableTag.isNotBlank() && lastNotifiedTag != availableTag
}

internal object UpdateDistributionPolicy {
    fun channelFor(installerPackageName: String?): UpdateDistributionChannel =
        if (installerPackageName == "com.android.vending") UpdateDistributionChannel.GOOGLE_PLAY
        else UpdateDistributionChannel.GITHUB_SIDELOAD
}
}

internal object UpdateSignerFingerprint {
    fun matches(actualSha256: String, trustedSha256: String): Boolean =
        trustedSha256.matches(Regex("[A-Fa-f0-9]{64}")) &&
            actualSha256.matches(Regex("[A-Fa-f0-9]{64}")) &&
            actualSha256.equals(trustedSha256, ignoreCase = true)
}
