package com.andsi.airlyrics.i18n

import android.app.LocaleManager
import android.content.Context
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.prefs.prefs
import java.util.Locale

object LanguageSettingsStore {
    const val MODE_SYSTEM = "system"
    const val MODE_ZH_CN = "zh-CN"
    const val MODE_ZH_TW = "zh-TW"
    const val MODE_EN = "en"
    const val MODE_ES = "es"
    const val MODE_JA = "ja"

    private const val PREFS = "airlyrics_language_settings"
    private const val KEY_MODE = "language_mode"
    private const val KEY_APP_LOCALES_MIGRATED = "app_locales_migrated"

    private fun store(context: Context) = prefs(context, PREFS)

    /**
     * Connects the existing language preference to Android's per-app language APIs.
     * On Android 13+, the system setting becomes the source of truth after a one-time
     * migration. Older versions continue restoring the app's own stored preference.
     */
    fun initialize(context: Context) {
        val preferences = store(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!preferences.getBoolean(KEY_APP_LOCALES_MIGRATED, false)) {
                val legacyMode = storedMode(context)
                val systemLocales = context.getSystemService(LocaleManager::class.java).applicationLocales
                if (systemLocales.isEmpty && preferences.contains(KEY_MODE)) {
                    setApplicationLocales(context, legacyMode)
                }
                preferences.setBoolean(KEY_APP_LOCALES_MIGRATED, true, commit = true)
            }
            syncStoredMode(context, systemMode(context))
        } else {
            setApplicationLocales(context, storedMode(context))
        }
    }

    fun getMode(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return systemMode(context).also { syncStoredMode(context, it) }
        }
        return storedMode(context)
    }

    private fun storedMode(context: Context): String {
        return when (val stored = store(context).getString(KEY_MODE, MODE_SYSTEM)) {
            MODE_ZH_CN, MODE_ZH_TW, MODE_EN, MODE_ES, MODE_JA -> stored
            else -> MODE_SYSTEM
        }
    }

    fun setMode(context: Context, mode: String) {
        val normalized = when (mode) {
            MODE_ZH_CN, MODE_ZH_TW, MODE_EN, MODE_ES, MODE_JA -> mode
            else -> MODE_SYSTEM
        }
        store(context).setString(KEY_MODE, normalized)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            store(context).setBoolean(KEY_APP_LOCALES_MIGRATED, true)
        }
        setApplicationLocales(context, normalized)
        // Older Android versions only recreate AppCompat activities. Notify running services too.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            context.sendBroadcast(LanguageChangedBroadcast.intent(context))
        }
    }

    private fun setApplicationLocales(context: Context, mode: String) {
        val tags = mode.takeUnless { it == MODE_SYSTEM }.orEmpty()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                LocaleList.forLanguageTags(tags)
        } else {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tags))
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun systemMode(context: Context): String {
        val tags = context.getSystemService(LocaleManager::class.java)
            .applicationLocales
            .toLanguageTags()
        return modeFromLanguageTags(tags)
    }

    private fun syncStoredMode(context: Context, mode: String) {
        if (storedMode(context) != mode) {
            store(context).setString(KEY_MODE, mode)
        }
    }

    internal fun modeFromLanguageTags(tags: String): String {
        val primaryTag = tags.substringBefore(',').trim()
        return when {
            primaryTag.equals(MODE_ZH_TW, ignoreCase = true) -> MODE_ZH_TW
            primaryTag.equals(MODE_ZH_CN, ignoreCase = true) -> MODE_ZH_CN
            primaryTag.equals(MODE_EN, ignoreCase = true) ||
                primaryTag.startsWith("en-", ignoreCase = true) -> MODE_EN
            primaryTag.equals(MODE_ES, ignoreCase = true) ||
                primaryTag.startsWith("es-", ignoreCase = true) -> MODE_ES
            primaryTag.equals(MODE_JA, ignoreCase = true) ||
                primaryTag.startsWith("ja-", ignoreCase = true) -> MODE_JA
            primaryTag.startsWith("zh-", ignoreCase = true) -> {
                val locale = Locale.forLanguageTag(primaryTag)
                if (locale.usesTraditionalChinese()) MODE_ZH_TW else MODE_ZH_CN
            }
            else -> MODE_SYSTEM
        }
    }

    fun currentDisplayName(context: Context): String {
        val mode = getMode(context)
        if (mode != MODE_SYSTEM) {
            val languageRes = when (mode) {
                MODE_ZH_CN -> R.string.ui_chinese_simplified
                MODE_ZH_TW -> R.string.ui_chinese_traditional
                MODE_ES -> R.string.ui_spanish
                MODE_JA -> R.string.ui_japanese
                else -> R.string.ui_english
            }
            return context.getString(languageRes)
        }

        return context.getString(R.string.ui_follow_system) + " · " + systemLanguageName(context)
    }

    internal fun matchesCurrentLanguage(context: Context, mode: String): Boolean {
        val target = if (mode == MODE_SYSTEM) {
            Resources.getSystem().configuration.locales[0]
        } else {
            Locale.forLanguageTag(mode)
        }
        return languageNameRes(target) == languageNameRes(context.resources.configuration.locales[0])
    }

    internal fun systemLanguageName(context: Context): String {
        val locale = Resources.getSystem().configuration.locales[0]
        return context.getString(languageNameRes(locale))
    }

    internal fun languageNameRes(locale: Locale): Int {
        if (locale.language.equals(MODE_ES, ignoreCase = true)) {
            return R.string.ui_spanish
        }

        if (locale.language.equals(MODE_JA, ignoreCase = true)) {
            return R.string.ui_japanese
        }

        if (!locale.isChineseLanguage()) {
            return R.string.ui_english
        }

        return if (locale.usesTraditionalChinese()) {
            R.string.ui_chinese_traditional
        } else {
            R.string.ui_chinese_simplified
        }
    }
}
