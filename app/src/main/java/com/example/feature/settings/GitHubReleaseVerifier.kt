package com.example.feature.settings

import com.example.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal sealed interface GitHubReleaseVerification {
    data class Confirmed(val releaseId: Long) : GitHubReleaseVerification
    data class Failed(val reason: String) : GitHubReleaseVerification
}

/** Confirms that the expected public GitHub Release and its build-time marker exist. */
internal object GitHubReleaseVerifier {
    private const val REPOSITORY = "zavorateam/daylight"
    private const val RELEASE_TAG = "v0.911.2026"
    private const val EXPECTED_RELEASE_URL =
        "https://github.com/$REPOSITORY/releases/tag/$RELEASE_TAG"
    private const val API_URL =
        "https://api.github.com/repos/$REPOSITORY/releases/tags/$RELEASE_TAG"
    private const val MAX_RESPONSE_BYTES = 64L * 1024L

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    fun check(): GitHubReleaseVerification {
        return try {
            val request = Request.Builder()
                .url(API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "Daylight-Clock/${BuildConfig.VERSION_NAME}")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return GitHubReleaseVerification.Failed("GitHub HTTP ${response.code}")
                }
                val body = response.body
                    ?: return GitHubReleaseVerification.Failed("GitHub returned an empty response")
                if (body.contentLength() > MAX_RESPONSE_BYTES) {
                    return GitHubReleaseVerification.Failed("GitHub response is too large")
                }
                val payload = body.source().use { source ->
                    source.request(MAX_RESPONSE_BYTES + 1L)
                    if (source.buffer.size > MAX_RESPONSE_BYTES) {
                        return GitHubReleaseVerification.Failed("GitHub response is too large")
                    }
                    source.readUtf8()
                }
                return parseReleasePayload(
                    payload = payload,
                    expectedVersionName = BuildConfig.VERSION_NAME,
                    expectedVerificationCode = BuildConfig.RELEASE_VERIFICATION_CODE
                )
            }
        } catch (_: IOException) {
            GitHubReleaseVerification.Failed("GitHub request failed; check your connection")
        } catch (_: JSONException) {
            GitHubReleaseVerification.Failed("GitHub returned invalid release metadata")
        } catch (_: RuntimeException) {
            GitHubReleaseVerification.Failed("GitHub release check could not be completed")
        }
    }

    internal fun parseReleasePayload(
        payload: String,
        expectedVersionName: String,
        expectedVerificationCode: String
    ): GitHubReleaseVerification {
        return try {
            val release = JSONObject(payload)
            val expectedTag = "v$expectedVersionName"
            if (release.optString("tag_name") != expectedTag || expectedTag != RELEASE_TAG) {
                return GitHubReleaseVerification.Failed("Release tag does not match this app")
            }
            if (release.optBoolean("draft", true) || release.optBoolean("prerelease", true)) {
                return GitHubReleaseVerification.Failed("GitHub Release is not published")
            }
            if (release.optString("html_url") != EXPECTED_RELEASE_URL) {
                return GitHubReleaseVerification.Failed("Release URL does not match the official repository")
            }
            val marker = "Verification code: $expectedVerificationCode"
            if (release.optString("body").lineSequence().none { it.trim() == marker }) {
                return GitHubReleaseVerification.Failed("Release verification code does not match")
            }
            val releaseId = release.optLong("id", 0L)
            if (releaseId <= 0L || release.optString("published_at").isBlank()) {
                return GitHubReleaseVerification.Failed("GitHub Release metadata is incomplete")
            }
            GitHubReleaseVerification.Confirmed(releaseId)
        } catch (_: JSONException) {
            GitHubReleaseVerification.Failed("GitHub returned invalid release metadata")
        }
    }
}
