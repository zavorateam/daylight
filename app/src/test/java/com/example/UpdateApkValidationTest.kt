package com.example

import com.example.feature.update.UpdateApkEvidence
import com.example.feature.update.UpdateApkSignatureVerifier
import com.example.feature.update.UpdateApkValidation
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class UpdateApkValidationTest {
    private val packageName = "ru.zavorateam.daylightclock.vkmpzq"
    private val signer = "A".repeat(64)

    private fun evidence(
        verified: Boolean = true,
        errors: Int = 0,
        warnings: Int = 0,
        signers: List<String> = listOf(signer),
        packageId: String = packageName,
        versionName: String? = "0.913.2026",
        versionCode: Long = 3L,
        minSdk: Int = 24
    ) = UpdateApkEvidence(verified, errors, warnings, signers, packageId, versionName, versionCode, minSdk)

    private fun accepts(value: UpdateApkEvidence): Boolean = UpdateApkValidation.isCompatible(
        evidence = value,
        expectedPackageName = packageName,
        expectedVersionName = "0.913.2026",
        expectedVersionCode = 3L,
        installedVersionCode = 2L,
        installedSignerSha256 = signer,
        deviceSdk = 36
    )

    @Test
    fun acceptsOnlyVerifiedSingleSignerMatchingInstalledIdentityAndNewerVersion() {
        assertTrue(accepts(evidence()))
        assertFalse(accepts(evidence(verified = false)))
        assertFalse(accepts(evidence(errors = 1)))
        assertFalse(accepts(evidence(warnings = 1)))
        assertFalse(accepts(evidence(packageId = "com.example.attacker")))
        assertFalse(accepts(evidence(versionCode = 2L)))
        assertFalse(accepts(evidence(versionCode = 1L)))
        assertFalse(accepts(evidence(versionName = "0.912.2026")))
        assertFalse(accepts(evidence(minSdk = 37)))
        assertFalse(accepts(evidence(minSdk = 23)))
    }

    @Test
    fun rejectsModifiedApkWhenVerifierReportsDigestOrSignatureFailure() {
        assertFalse(accepts(evidence(verified = false, errors = 1)))
    }

    @Test
    fun rejectsSignerMismatchAndMultipleSigners() {
        assertFalse(accepts(evidence(signers = listOf("B".repeat(64)))))
        assertFalse(accepts(evidence(signers = listOf(signer, "B".repeat(64)))))
    }

    @Test
    fun apksigRejectsMalformedAndUnsignedArchiveBytes() {
        val malformed = File.createTempFile("daylight-invalid-", ".apk")
        val unsigned = File.createTempFile("daylight-unsigned-", ".apk")
        try {
            malformed.writeBytes("not an APK".toByteArray())
            val malformedResult = UpdateApkSignatureVerifier.inspect(
                malformed, 24, 36, packageName, "0.913.2026", 3L
            )
            assertTrue(
                malformedResult == null || !malformedResult.signatureVerified || malformedResult.signatureErrorCount > 0
            )

            ZipOutputStream(unsigned.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zip.write("<manifest package=\"$packageName\" />".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("classes.dex"))
                zip.write(byteArrayOf(1, 2, 3))
                zip.closeEntry()
            }
            val result = UpdateApkSignatureVerifier.inspect(
                unsigned, 24, 36, packageName, "0.913.2026", 3L
            )
            assertTrue(result == null || !result.signatureVerified || result.signatureErrorCount > 0)
        } finally {
            malformed.delete()
            unsigned.delete()
        }
    }
}
