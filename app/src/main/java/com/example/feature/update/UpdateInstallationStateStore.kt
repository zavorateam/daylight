package com.example.feature.update

import android.content.Context
import android.content.SharedPreferences
import java.io.File

internal data class InstalledUpdateMarker(
    val versionCode: Long,
    val tag: String
)

/** Durable hand-off state for the sideload installer lifecycle. */
internal object UpdateInstallationStateStore {
    private const val PREFERENCES = "app_updates"
    private const val KEY_PENDING_TAG = "installation_pending_tag"
    private const val KEY_PENDING_VERSION_CODE = "installation_pending_version_code"
    private const val KEY_INSTALLED_TAG = "installation_confirmed_tag"
    private const val KEY_INSTALLED_VERSION_CODE = "installation_confirmed_version_code"

    fun recordPending(context: Context, tag: String, versionCode: Long): Boolean {
        if (!tag.matches(Regex("v[0-9]+(?:\\.[0-9]+){1,3}")) || versionCode <= 0L) return false
        return runCatching {
            preferences(context).edit()
                .putString(KEY_PENDING_TAG, tag)
                .putLong(KEY_PENDING_VERSION_CODE, versionCode)
                .remove(KEY_INSTALLED_TAG)
                .remove(KEY_INSTALLED_VERSION_CODE)
                .commit()
        }.getOrDefault(false)
    }

    fun clearPending(context: Context, tag: String, versionCode: Long) {
        runCatching {
            val prefs = preferences(context)
            val pending = readPending(prefs) ?: return
            if (pending.tag == tag && pending.versionCode == versionCode) {
                prefs.edit().remove(KEY_PENDING_TAG).remove(KEY_PENDING_VERSION_CODE).commit()
            }
        }
    }

    /** Called only for ACTION_MY_PACKAGE_REPLACED, after PackageManager reports the live version. */
    fun confirmPackageReplaced(context: Context, installedVersionCode: Long): Boolean {
        if (installedVersionCode <= 0L) return false
        val confirmed = runCatching {
            val prefs = preferences(context)
            val pending = readPending(prefs) ?: return false
            if (pending.versionCode != installedVersionCode) return false

            prefs.edit()
                .putString(KEY_INSTALLED_TAG, pending.tag)
                .putLong(KEY_INSTALLED_VERSION_CODE, installedVersionCode)
                .remove(KEY_PENDING_TAG)
                .remove(KEY_PENDING_VERSION_CODE)
                .commit()
        }.getOrDefault(false)
        if (confirmed) {
            // Confirmation is durable before cleanup; stale files can be removed on a later pass.
            runCatching { cleanupObsoleteApks(context.filesDir) }
        }
        return confirmed
    }

    fun consumeInstalled(context: Context): InstalledUpdateMarker? = runCatching {
        val prefs = preferences(context)
        val marker = readInstalled(prefs) ?: return null
        if (prefs.edit().remove(KEY_INSTALLED_TAG).remove(KEY_INSTALLED_VERSION_CODE).commit()) marker else null
    }.getOrNull()

    fun pendingTag(context: Context): String? = runCatching {
        readPending(preferences(context))?.tag
    }.getOrNull()

    /** Unknown/corrupt pending state is treated as present so cleanup cannot delete a live installer APK. */
    fun hasPendingMarker(context: Context): Boolean = runCatching {
        val values = preferences(context).all
        KEY_PENDING_TAG in values || KEY_PENDING_VERSION_CODE in values
    }.getOrDefault(true)

    private fun readPending(prefs: SharedPreferences): InstalledUpdateMarker? {
        val values = prefs.all
        if (KEY_PENDING_TAG !in values && KEY_PENDING_VERSION_CODE !in values) return null
        val tag = values[KEY_PENDING_TAG] as? String ?: return null
        val versionCode = values[KEY_PENDING_VERSION_CODE] as? Long ?: return null
        if (!tag.matches(Regex("v[0-9]+(?:\\.[0-9]+){1,3}")) || versionCode <= 0L) return null
        return InstalledUpdateMarker(versionCode, tag)
    }

    private fun readInstalled(prefs: SharedPreferences): InstalledUpdateMarker? {
        val values = prefs.all
        if (KEY_INSTALLED_TAG !in values && KEY_INSTALLED_VERSION_CODE !in values) return null
        val tag = values[KEY_INSTALLED_TAG] as? String ?: return null
        val versionCode = values[KEY_INSTALLED_VERSION_CODE] as? Long ?: return null
        if (!tag.matches(Regex("v[0-9]+(?:\\.[0-9]+){1,3}")) || versionCode <= 0L) return null
        return InstalledUpdateMarker(versionCode, tag)
    }

    private fun cleanupObsoleteApks(filesDir: File) {
        val updatesDirectory = File(filesDir, "updates")
        if (!updatesDirectory.isDirectory) return
        updatesDirectory.listFiles()?.filter { child ->
            child.isFile && (child.extension == "apk" || child.name.endsWith(".part"))
        }?.forEach { child ->
            runCatching { child.delete() }
        }
    }

    private fun preferences(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
