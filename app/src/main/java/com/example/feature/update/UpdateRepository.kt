package com.example.feature.update

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit

internal class UpdateRepository(
    private val context: Context,
    private val client: OkHttpClient = defaultClient(),
    private val preferences: SharedPreferences = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE),
    private val channelOverride: UpdateDistributionChannel? = null,
    private val notificationSender: (Context, UpdateRelease) -> Boolean = { appContext, release ->
        UpdateNotifier.notify(appContext, release)
    }
) {
    fun check(): UpdateCheckResult = synchronized(CHECK_LOCK) { checkInternal() }

    private fun checkInternal(): UpdateCheckResult {
        if (distributionChannel() == UpdateDistributionChannel.GOOGLE_PLAY) {
            return UpdateCheckResult.Failed("Updates for this installation are managed by Google Play")
        }
        val now = System.currentTimeMillis()
        val retryAt = try {
            preferences.getLong(KEY_RETRY_AT, 0L)
        } catch (_: RuntimeException) {
            0L
        }
        if (now < retryAt) return UpdateCheckResult.Failed("Update check is temporarily delayed; retry later")
        return try {
            val request = Request.Builder()
                .url(RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "Daylight-Clock/${context.packageName}")
                .get().build()
                client.newBuilder().callTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
                    .build().newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val delay = if (response.code == 403 || response.code == 429) RATE_LIMIT_BACKOFF_MS else FAILURE_BACKOFF_MS
                    return failWithBackoff(now, "GitHub update check failed (HTTP ${response.code})", delay)
                }
                val body = response.body ?: return failWithBackoff(now, "GitHub returned an empty response")
                if (body.contentLength() > MAX_METADATA_BYTES) {
                    return failWithBackoff(now, "GitHub metadata exceeds the size limit")
                }
                val source = body.source()
                source.request(MAX_METADATA_BYTES + 1L)
                if (source.buffer.size > MAX_METADATA_BYTES) {
                    return failWithBackoff(now, "GitHub metadata exceeds the size limit")
                }
                val result = UpdateReleaseMetadata.parse(
                    source.readUtf8(), context.packageName, installedVersionCode()
                )
                preferences.edit()
                    .putLong(KEY_LAST_CHECKED, now)
                    .putLong(
                        KEY_RETRY_AT,
                        if (result is UpdateCheckResult.Failed) now + FAILURE_BACKOFF_MS else 0L
                    )
                    .commit()
                if (result is UpdateCheckResult.Available) {
                    notifyReleaseIfNeeded(result.release)
                }
                result
            }
        } catch (_: IOException) {
            failWithBackoff(now, "Update check failed; check your connection")
        } catch (_: RuntimeException) {
            failWithBackoff(now, "Update check could not be completed")
        }
    }

    /**
     * Reserves a tag durably before handing it to Android. A reservation left by a process
     * death suppresses a possible duplicate; only accepted deliveries enter notification history.
     * CHECK_LOCK serializes this read/reserve/deliver/record sequence across repository instances.
     */
    private fun notifyReleaseIfNeeded(release: UpdateRelease) {
        if (NOTIFICATION_PERSISTENCE_FAILURES.containsKey(preferences)) return
        if (!runCatching { UpdateNotifier.notificationsEnabled(context) }.getOrDefault(false)) return

        val all = try {
            preferences.all
        } catch (_: RuntimeException) {
            return
        }
        val historyValue = all[KEY_NOTIFIED_HISTORY]
        val history = when (historyValue) {
            null -> linkedSetOf<String>()
            is Set<*> -> if (historyValue.all { it is String }) historyValue.filterIsInstance<String>().toCollection(linkedSetOf()) else return
            else -> return
        }
        val pendingValue = all[KEY_PENDING_NOTIFICATIONS]
        val pending = when (pendingValue) {
            null -> linkedSetOf<String>()
            is Set<*> -> if (pendingValue.all { it is String }) pendingValue.filterIsInstance<String>().toCollection(linkedSetOf()) else return
            else -> return
        }

        // Migrate the former single-tag value once. Inspect all() first so a corrupt value type
        // cannot escape through SharedPreferences.getString() as ClassCastException.
        if (KEY_NOTIFIED_HISTORY !in all) {
            when (val legacyValue = all[KEY_LAST_NOTIFIED]) {
                null -> Unit
                is String -> if (legacyValue.isNotBlank()) history += legacyValue
                else -> return
            }
            if (!commitNotificationState(history, pending)) {
                NOTIFICATION_PERSISTENCE_FAILURES[preferences] = Unit
                return
            }
        }

        if (release.tag.isBlank() || release.tag in history || release.tag in pending) return

        pending += release.tag
        if (!commitNotificationState(history, pending)) {
            NOTIFICATION_PERSISTENCE_FAILURES[preferences] = Unit
            return
        }

        val accepted = try {
            notificationSender(context, release)
        } catch (_: RuntimeException) {
            false
        }
        if (accepted) {
            history += release.tag
            pending -= release.tag
            // If this commit fails, the already committed reservation remains durable and keeps
            // the release suppressed. The history is never claimed to contain an unaccepted send.
            val committed = commitNotificationState(history, pending)
            if (!committed) NOTIFICATION_PERSISTENCE_FAILURES[preferences] = Unit
        } else {
            pending -= release.tag
            // A failed cleanup leaves a conservative reservation on disk; it is not history.
            if (!commitNotificationState(history, pending)) {
                NOTIFICATION_PERSISTENCE_FAILURES[preferences] = Unit
            }
        }
    }

    private fun commitNotificationState(history: Set<String>, pending: Set<String>): Boolean = try {
        preferences.edit()
            .putStringSet(KEY_NOTIFIED_HISTORY, history)
            .putStringSet(KEY_PENDING_NOTIFICATIONS, pending)
            .commit()
    } catch (_: RuntimeException) {
        false
    }

    private fun failWithBackoff(now: Long, reason: String, delayMs: Long = FAILURE_BACKOFF_MS) =
        UpdateCheckResult.Failed(reason).also {
            preferences.edit().putLong(KEY_LAST_CHECKED, now).putLong(KEY_RETRY_AT, now + delayMs).commit()
        }

    fun download(release: UpdateRelease): File {
        kotlin.check(distributionChannel() == UpdateDistributionChannel.GITHUB_SIDELOAD) {
            "Google Play installations must be updated through Google Play"
        }
        require(release.apkUrl == "https://github.com/zavorateam/daylight/releases/download/${release.tag}/app-release.apk")
        val target = File(context.filesDir, "updates/${release.tag}.apk")
        val hasPendingInstall = UpdateInstallationStateStore.hasPendingMarker(context)
        val pendingTag = UpdateInstallationStateStore.pendingTag(context)
        if (hasPendingInstall && pendingTag == null) {
            throw IllegalStateException("Pending installation state is malformed; refusing to replace update APKs")
        }
        if (pendingTag == release.tag) {
            return findVerifiedDownloaded(release)
                ?: throw IllegalStateException("The pending installer APK is missing or no longer verifies")
        }
        val pendingApk = pendingTag?.let { File(target.parentFile, "$it.apk") }
        val response = executeDownload(release.apkUrl)
        return response.use {
            kotlin.check(response.isSuccessful) { "APK download failed (HTTP ${response.code})" }
            val body = response.body ?: error("APK response is empty")
            val responseSize = body.contentLength()
            val expectedSize = release.apkSizeBytes
            kotlin.check((responseSize == -1L || responseSize == expectedSize) && expectedSize in 1L..MAX_APK_BYTES) {
                "APK size does not match the release metadata or exceeds the limit"
            }
            target.parentFile?.mkdirs()

            target.parentFile?.listFiles()?.filter {
                it.name.endsWith(".part") || (it.extension == "apk" && it != target && it != pendingApk)
            }?.forEach { obsolete -> runCatching { obsolete.delete() } }
            val temporary = File(target.parentFile, "${target.name}.part")
            try {
                body.byteStream().use { input ->
                    temporary.outputStream().use { output ->
                        BoundedApkCopy.copy(input, output, expectedSize)
                    }
                }
                kotlin.check(UpdateAssetDigest.matches(temporary, release.apkSha256)) {
                    "Downloaded APK SHA-256 does not match the GitHub release asset digest"
                }
                kotlin.check(verifyApkSigner(temporary, release.versionCode, release.versionName, release.apkSha256)) {
                    "APK package, version, signature or signer verification failed"
                }
                if (target.exists()) target.delete()
                kotlin.check(temporary.renameTo(target)) { "Downloaded APK could not be finalized" }
                target
            } catch (failure: Throwable) {
                temporary.delete()
                throw failure
            }
        }
    }

    fun verifyForInstall(file: File, release: UpdateRelease): VerifiedUpdateApk? {
        if (distributionChannel() != UpdateDistributionChannel.GITHUB_SIDELOAD || !isInternalUpdateFile(file)) return null
        val verified = runCatching {
            verifyApkSigner(file, release.versionCode, release.versionName, release.apkSha256)
        }.getOrDefault(false)
        return if (verified) VerifiedUpdateApk(file, release) else null
    }

    fun launchInstaller(verifiedApk: VerifiedUpdateApk): Boolean {
        kotlin.check(distributionChannel() == UpdateDistributionChannel.GITHUB_SIDELOAD) {
            "Google Play installations must be updated through Google Play"
        }
        val file = verifiedApk.file
        kotlin.check(isInternalUpdateFile(file) && file.isFile) { "Verified APK is no longer available" }
        // Revalidate after the unknown-source settings round-trip and immediately before
        // handing the exact file to Package Installer; a VerifiedUpdateApk is not a file lock.
        kotlin.check(
            verifyApkSigner(
                file,
                verifiedApk.release.versionCode,
                verifiedApk.release.versionName,
                verifiedApk.release.apkSha256
            )
        ) { "Downloaded APK changed after verification; download it again" }
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }

    private fun isInternalUpdateFile(file: File): Boolean = try {
        file.canonicalPath.startsWith(File(context.filesDir, "updates").canonicalPath + File.separator)
    } catch (_: IOException) {
        false
    }

    fun findVerifiedDownloaded(release: UpdateRelease): File? {
        val file = File(context.filesDir, "updates/${release.tag}.apk")
        return file.takeIf {
            it.isFile && it.length() == release.apkSizeBytes &&
                runCatching {
                    verifyApkSigner(it, release.versionCode, release.versionName, release.apkSha256)
                }.getOrDefault(false)
        }
    }

    fun distributionChannel(): UpdateDistributionChannel {
        channelOverride?.let { return it }
        val installer = try {
            if (Build.VERSION.SDK_INT >= 30) context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
            else @Suppress("DEPRECATION") context.packageManager.getInstallerPackageName(context.packageName)
        } catch (_: Exception) {
            null
        }
        return UpdateDistributionPolicy.channelFor(installer)
    }

    fun openPlayStore() {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(market)
        } catch (_: android.content.ActivityNotFoundException) {
            context.startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun executeDownload(initialUrl: String): okhttp3.Response {
        var current = initialUrl
        val deadline = SystemClock.elapsedRealtime() + MAX_DOWNLOAD_DURATION_MS
        repeat(MAX_REDIRECTS + 1) { redirectCount ->
            kotlin.check(isAllowedDownloadUrl(current)) { "APK download redirected outside trusted HTTPS hosts" }
            val remaining = deadline - SystemClock.elapsedRealtime()
            kotlin.check(remaining > 0L) { "APK download timed out" }
            val response = client.newBuilder().callTimeout(remaining, TimeUnit.MILLISECONDS)
                .build().newCall(Request.Builder().url(current).get().build()).execute()
            if (response.code !in REDIRECT_CODES) return response
            val location = response.header("Location")
            response.close()
            kotlin.check(redirectCount < MAX_REDIRECTS && !location.isNullOrBlank()) { "APK download redirect limit exceeded" }
            current = java.net.URI(current).resolve(location).toString()
        }
        error("APK download redirect limit exceeded")
    }

    private fun isAllowedDownloadUrl(value: String): Boolean = try {
        val uri = Uri.parse(value)
        uri.scheme == "https" && uri.host in ALLOWED_DOWNLOAD_HOSTS &&
            (uri.port == -1 || uri.port == 443) && uri.userInfo == null
    } catch (_: RuntimeException) {
        false
    }

    fun installedVersionCode(): Long {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") context.packageManager.getPackageInfo(context.packageName, 0)
        }
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }

    private fun verifyApkSigner(
        file: File,
        expectedVersionCode: Long?,
        expectedVersionName: String?,
        expectedSha256: String
    ): Boolean {
        if (!UpdateAssetDigest.matches(file, expectedSha256)) return false
        val installedSignerFingerprint = installedSignerFingerprint() ?: return false
        val info = try {
            context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
        } catch (_: RuntimeException) {
            return false
        } ?: return false
        if (info.packageName != context.packageName) return false
        val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        val minimumSdk = info.applicationInfo?.minSdkVersion ?: return false
        val evidence = UpdateApkSignatureVerifier.inspect(
            file = file,
            minSdk = minimumSdk,
            maxSdk = Build.VERSION.SDK_INT,
            packageName = info.packageName,
            versionName = info.versionName,
            versionCode = versionCode
        ) ?: return false
        return UpdateApkValidation.isCompatible(
            evidence = evidence,
            expectedPackageName = context.packageName,
            expectedVersionName = expectedVersionName,
            expectedVersionCode = expectedVersionCode,
            installedVersionCode = installedVersionCode(),
            installedSignerSha256 = installedSignerFingerprint,
            deviceSdk = Build.VERSION.SDK_INT
        )
    }

    private fun installedSignerFingerprint(): String? {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val info = try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION") context.packageManager.getPackageInfo(context.packageName, flags)
            }
        } catch (_: Exception) {
            return null
        }
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION") info.signatures
        } ?: return null
        if (signatures.size != 1) return null
        val digest = MessageDigest.getInstance("SHA-256").digest(signatures.single().toByteArray())
            .joinToString("") { "%02X".format(it.toInt() and 0xff) }
        return digest
    }

    companion object {
        const val RELEASE_API = "https://api.github.com/repos/zavorateam/daylight/releases/latest"
        const val MAX_METADATA_BYTES = 64L * 1024L
        const val MAX_APK_BYTES = 150L * 1024L * 1024L
        private const val KEY_LAST_CHECKED = "last_checked"
        private const val KEY_LAST_NOTIFIED = "last_notified_release"
        private const val KEY_NOTIFIED_HISTORY = "notified_release_history"
        private const val KEY_PENDING_NOTIFICATIONS = "pending_release_notifications"
        private const val KEY_RETRY_AT = "retry_at"
        private const val FAILURE_BACKOFF_MS = 30L * 60L * 1000L
        private const val RATE_LIMIT_BACKOFF_MS = 6L * 60L * 60L * 1000L
        private const val MAX_REDIRECTS = 5
        private const val MAX_DOWNLOAD_DURATION_MS = 2L * 60L * 1000L
        private val CHECK_LOCK = Any()
        private val NOTIFICATION_PERSISTENCE_FAILURES = WeakHashMap<SharedPreferences, Unit>()
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val ALLOWED_DOWNLOAD_HOSTS = setOf(
            "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"
        )

        private fun defaultClient() = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(2, TimeUnit.MINUTES)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}

internal object BoundedApkCopy {
    fun copy(input: InputStream, output: OutputStream, declaredSize: Long): Long {
        require(declaredSize in 1L..UpdateRepository.MAX_APK_BYTES) { "APK size is invalid" }
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            kotlin.check(total <= UpdateRepository.MAX_APK_BYTES && total <= declaredSize) {
                "APK download exceeded its declared size"
            }
            output.write(buffer, 0, count)
        }
        kotlin.check(total == declaredSize) { "APK download was interrupted" }
        return total
    }
}
