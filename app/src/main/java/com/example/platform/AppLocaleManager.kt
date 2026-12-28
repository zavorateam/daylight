package com.example.platform

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

data class AppLanguageOption(
    val tag: String,
    val nativeLabel: String
)

object AppLocaleManager {

    private const val PREFS_NAME = "daylight_i18n"
    private const val KEY_LANGUAGE_TAG = "app_language_tag"

    /**
     * Empty tag represents follow-system default; explicit tags cover the 6 most spoken world
     * languages (en, zh, hi, es, ar, fr) plus Russian (ru).
     */
    val supportedLanguages: List<AppLanguageOption> = listOf(
        AppLanguageOption(tag = "", nativeLabel = ""),
        AppLanguageOption(tag = "en", nativeLabel = "English"),
        AppLanguageOption(tag = "zh", nativeLabel = "中文"),
        AppLanguageOption(tag = "hi", nativeLabel = "हिन्दी"),
        AppLanguageOption(tag = "es", nativeLabel = "Español"),
        AppLanguageOption(tag = "ar", nativeLabel = "العربية"),
        AppLanguageOption(tag = "fr", nativeLabel = "Français"),
        AppLanguageOption(tag = "ru", nativeLabel = "Русский")
    )

    val supportedTags: Set<String> = setOf("en", "zh", "hi", "es", "ar", "fr", "ru")

    fun normalizeTag(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val clean = raw.trim().replace('_', '-')
        val primary = clean.substringBefore('-').lowercase(Locale.US)
        val mapped = when (primary) {
            "in" -> "id"
            "iw" -> "he"
            else -> primary
        }
        return if (mapped in supportedTags) mapped else ""
    }

    fun getSelectedLanguageTag(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = runCatching { context.getSystemService(LocaleManager::class.java) }.getOrNull()
            if (lm != null) {
                val appLocales = lm.applicationLocales
                if (!appLocales.isEmpty) {
                    val norm = normalizeTag(appLocales[0]?.toLanguageTag())
                    if (norm.isNotEmpty()) return norm
                }
            }
        }
        // Locale preferences are optional presentation state. If storage is temporarily
        // unavailable/corrupt, follow the system locale rather than failing receivers or app startup.
        val storedTag = try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_LANGUAGE_TAG, "")
        } catch (_: RuntimeException) {
            ""
        }
        return normalizeTag(storedTag)
    }

    fun setAppLanguage(context: Context, tag: String) {
        val normalized = normalizeTag(tag)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE_TAG, normalized)
            .commit()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = runCatching { context.getSystemService(LocaleManager::class.java) }.getOrNull()
            if (lm != null) {
                lm.applicationLocales = if (normalized.isEmpty()) {
                    LocaleList.getEmptyLocaleList()
                } else {
                    LocaleList.forLanguageTags(normalized)
                }
            }
        }
    }

    fun resolveSystemLocale(): Locale {
        val sysConfig = runCatching { Resources.getSystem().configuration }.getOrNull()
        val sysLocale = if (sysConfig != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            if (!sysConfig.locales.isEmpty) sysConfig.locales[0] else Locale.getDefault()
        } else {
            @Suppress("DEPRECATION")
            sysConfig?.locale ?: Locale.getDefault()
        }
        return sysLocale ?: Locale.ENGLISH
    }

    fun resolveActiveLocale(context: Context): Locale {
        val tag = getSelectedLanguageTag(context)
        return if (tag.isNotEmpty()) {
            localeForTag(tag)
        } else {
            resolveSystemLocale()
        }
    }

    fun localeForTag(tag: String): Locale {
        val normalized = normalizeTag(tag)
        return when (normalized) {
            "zh" -> Locale.SIMPLIFIED_CHINESE
            "hi" -> Locale("hi", "IN")
            "es" -> Locale("es", "ES")
            "ar" -> Locale("ar", "EG")
            "fr" -> Locale.FRENCH
            "ru" -> Locale("ru", "RU")
            "en" -> Locale.ENGLISH
            else -> resolveSystemLocale()
        }
    }

    fun wrapContext(base: Context): Context {
        val tag = getSelectedLanguageTag(base)
        if (tag.isEmpty()) return base
        val targetLocale = localeForTag(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(targetLocale)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            config.setLocales(LocaleList(targetLocale))
        }
        config.setLayoutDirection(targetLocale)
        return base.createConfigurationContext(config)
    }

    fun localizedContext(context: Context): Context {
        val app = context.applicationContext ?: context
        return wrapContext(app)
    }
}
