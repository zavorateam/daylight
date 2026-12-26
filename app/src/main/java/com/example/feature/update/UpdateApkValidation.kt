package com.example.feature.update

import com.android.apksig.ApkVerifier
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

internal data class VerifiedUpdateApk internal constructor(val file: File, val release: UpdateRelease)

internal object UpdateAssetDigest {
    fun isValidSha256(value: String): Boolean = value.matches(Regex("(?i)^[0-9a-f]{64}$"))

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun matches(file: File, expectedSha256: String): Boolean =
        isValidSha256(expectedSha256) && runCatching { sha256(file) }
            .getOrNull()?.equals(expectedSha256, ignoreCase = true) == true
}

internal data class UpdateApkEvidence(
    val signatureVerified: Boolean,
    val signatureErrorCount: Int,
    val signatureWarningCount: Int,
    val signerSha256: List<String>,
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val minSdk: Int
)

internal object UpdateApkSignatureVerifier {
    fun inspect(
        file: File,
        minSdk: Int,
        maxSdk: Int,
        packageName: String,
        versionName: String?,
        versionCode: Long
    ): UpdateApkEvidence? {
        val result = try {
            ApkVerifier.Builder(file)
                .setMinCheckedPlatformVersion(minSdk)
                .setMaxCheckedPlatformVersion(maxSdk)
                .build()
                .verify()
        } catch (_: Exception) {
            return null
        }
        val signerFingerprints = try {
            result.signerCertificates.map { certificate ->
                MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
                    .joinToString("") { "%02X".format(it.toInt() and 0xff) }
            }
        } catch (_: Exception) {
            return null
        }
        val signerErrors = result.v1SchemeSigners.sumOf { it.errors.size } +
            result.v1SchemeIgnoredSigners.sumOf { it.errors.size } +
            result.v2SchemeSigners.sumOf { it.errors.size } +
            result.v3SchemeSigners.sumOf { it.errors.size } +
            result.v31SchemeSigners.sumOf { it.errors.size } +
            result.v4SchemeSigners.sumOf { it.errors.size }
        val signerWarnings = result.v1SchemeSigners.sumOf { it.warnings.size } +
            result.v1SchemeIgnoredSigners.sumOf { it.warnings.size } +
            result.v2SchemeSigners.sumOf { it.warnings.size } +
            result.v3SchemeSigners.sumOf { it.warnings.size } +
            result.v31SchemeSigners.sumOf { it.warnings.size } +
            result.v4SchemeSigners.sumOf { it.warnings.size }
        val sourceStampErrors = result.sourceStampInfo?.errors?.size ?: 0
        val sourceStampWarnings = result.sourceStampInfo?.warnings?.size ?: 0
        return UpdateApkEvidence(
            signatureVerified = result.isVerified,
            signatureErrorCount = result.errors.size + signerErrors + sourceStampErrors,
            signatureWarningCount = result.warnings.size + signerWarnings + sourceStampWarnings,
            signerSha256 = signerFingerprints,
            packageName = packageName,
            versionName = versionName,
            versionCode = versionCode,
            minSdk = minSdk
        )
    }
}

internal object UpdateApkValidation {
    fun isCompatible(
        evidence: UpdateApkEvidence,
        expectedPackageName: String,
        expectedVersionName: String?,
        expectedVersionCode: Long?,
        installedVersionCode: Long,
        installedSignerSha256: String,
        deviceSdk: Int
    ): Boolean {
        if (!evidence.signatureVerified || evidence.signatureErrorCount != 0 || evidence.signatureWarningCount != 0) return false
        if (evidence.signerSha256.size != 1) return false
        if (evidence.packageName != expectedPackageName) return false
        if (expectedVersionName != null && evidence.versionName != expectedVersionName) return false
        if (evidence.versionCode <= installedVersionCode) return false
        if (expectedVersionCode != null && evidence.versionCode != expectedVersionCode) return false
        if (evidence.minSdk < 24 || evidence.minSdk > deviceSdk) return false
        return UpdateSignerFingerprint.matches(evidence.signerSha256.single(), installedSignerSha256)
    }
}
