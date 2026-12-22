package com.example

import com.example.feature.settings.GitHubReleaseVerification
import com.example.feature.settings.GitHubReleaseVerifier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GitHubReleaseVerifierTest {
    private val code = "5844446406279934934"

    private fun payload(
        tag: String = "v0.911.2026",
        body: String = "Personal unverified build\nVerification code: $code",
        draft: Boolean = false,
        prerelease: Boolean = false,
        url: String = "https://github.com/zavorateam/daylight/releases/tag/v0.911.2026",
        id: Long = 123456789L,
        publishedAt: String = "2026-12-22T20:00:00Z"
    ): String = JSONObject()
        .put("id", id)
        .put("tag_name", tag)
        .put("html_url", url)
        .put("body", body)
        .put("draft", draft)
        .put("prerelease", prerelease)
        .put("published_at", publishedAt)
        .toString()

    @Test
    fun confirmsOnlyPublishedExpectedReleaseWithExactUniqueCode() {
        val result = GitHubReleaseVerifier.parseReleasePayload(
            payload(),
            expectedVersionName = "0.911.2026",
            expectedVerificationCode = code
        )

        assertEquals(GitHubReleaseVerification.Confirmed(123456789L), result)
    }

    @Test
    fun rejectsWrongVerificationCode() {
        val result = GitHubReleaseVerifier.parseReleasePayload(
            payload(body = "Verification code: 1111111111111111111"),
            "0.911.2026",
            code
        )
        assertTrue(result is GitHubReleaseVerification.Failed)
    }

    @Test
    fun rejectsWrongTagAndRepositoryUrl() {
        val wrongTag = GitHubReleaseVerifier.parseReleasePayload(
            payload(tag = "v0.911.2025"), "0.911.2026", code
        )
        val wrongUrl = GitHubReleaseVerifier.parseReleasePayload(
            payload(url = "https://example.com/releases/tag/v0.911.2026"),
            "0.911.2026",
            code
        )
        assertTrue(wrongTag is GitHubReleaseVerification.Failed)
        assertTrue(wrongUrl is GitHubReleaseVerification.Failed)
    }

    @Test
    fun rejectsDraftPrereleaseAndIncompleteMetadata() {
        val draft = GitHubReleaseVerifier.parseReleasePayload(
            payload(draft = true), "0.911.2026", code
        )
        val prerelease = GitHubReleaseVerifier.parseReleasePayload(
            payload(prerelease = true), "0.911.2026", code
        )
        val missingId = GitHubReleaseVerifier.parseReleasePayload(
            payload(id = 0L), "0.911.2026", code
        )
        val missingDate = GitHubReleaseVerifier.parseReleasePayload(
            payload(publishedAt = ""), "0.911.2026", code
        )
        assertTrue(draft is GitHubReleaseVerification.Failed)
        assertTrue(prerelease is GitHubReleaseVerification.Failed)
        assertTrue(missingId is GitHubReleaseVerification.Failed)
        assertTrue(missingDate is GitHubReleaseVerification.Failed)
    }

    @Test
    fun rejectsMalformedJson() {
        val result = GitHubReleaseVerifier.parseReleasePayload("not-json", "0.911.2026", code)
        assertTrue(result is GitHubReleaseVerification.Failed)
    }
}
