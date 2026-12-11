package com.andsi.airlyrics.settings.store

import android.content.Context
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.LyricsSettings
import com.andsi.airlyrics.core.model.LyricsInterludeSettings
import com.andsi.airlyrics.core.prefs.prefs

object LyricsSettingsStore {
    private const val PREFS_NAME = "lyrics_settings"
    private const val KEY_LYRICS_SOURCE_ORDER = "lyrics_source_order"
    // Legacy single-source key. Keep it as a migration input and downgrade-compatible mirror.
    private const val KEY_LYRICS_SOURCE = "lyrics_source"
    private const val LYRICS_SOURCE_SEPARATOR = ","
    private const val KEY_AUTO_SEARCH_ONLINE = "auto_search_online"
    private const val KEY_AUTO_SAVE_LOCAL = "auto_save_local"
    private const val KEY_CONTENT_DISPLAY_MODE = "content_display_mode"
    private const val KEY_SCRIPT_PREFERENCE = "script_preference"
    private const val KEY_LINE_DISPLAY_MODE = "line_display_mode"
    private const val KEY_WORD_BY_WORD_ANIMATION_MODE = "word_by_word_animation_mode"
    private const val KEY_HIDE_UNSUNG_WORDS = "hide_unsung_words"
    private const val KEY_SWITCH_ANIMATION_MODE = "switch_animation_mode"
    private const val KEY_INTERLUDE_ANIMATION_ENABLED = "interlude_animation_enabled"
    private const val KEY_INTERLUDE_MINIMUM_INTERVAL_SECONDS = "interlude_minimum_interval_seconds"
    // Persisted compatibility contract. Do not change the serialized value.
    private const val KEY_WORD_BY_WORD_LYRICS_ENABLED = "karaoke_lyrics_enabled"

    private fun store(context: Context) = prefs(context, PREFS_NAME)

    fun getLyricsSearchSources(context: Context): List<LyricsSearchSource> {
        val preferences = store(context)
        val persistedOrder = preferences.getString(KEY_LYRICS_SOURCE_ORDER)
        val persistedSources = deserializeLyricsSearchSources(persistedOrder)
        if (isRecognizedPersistedSourceOrder(persistedOrder, persistedSources)) {
            return persistedSources
        }

        val legacySource = LyricsSearchSource.fromKeyOrNull(
            preferences.getString(KEY_LYRICS_SOURCE)
        )
        return legacySource
            ?.takeIf { it in LyricsSearchSource.onlineSources }
            ?.let(::listOf)
            ?: emptyList()
    }

    fun setLyricsSearchSources(
        context: Context,
        lyricsSearchSources: List<LyricsSearchSource>
    ) {
        val normalizedSources = lyricsSearchSources
            .filter { it in LyricsSearchSource.onlineSources }
            .distinct()

        store(context).edit {
            putString(
                KEY_LYRICS_SOURCE_ORDER,
                normalizedSources.joinToString(LYRICS_SOURCE_SEPARATOR) { it.key }
            )
            putString(
                KEY_LYRICS_SOURCE,
                normalizedSources.firstOrNull()?.key ?: LyricsSearchSource.LOCAL_ONLY.key
            )
        }
    }

    fun isAutoSearchOnlineEnabled(context: Context): Boolean {
        val preferences = store(context)
        val persistedOrder = preferences.getString(KEY_LYRICS_SOURCE_ORDER)
        val persistedSources = deserializeLyricsSearchSources(persistedOrder)
        if (isRecognizedPersistedSourceOrder(persistedOrder, persistedSources)) {
            return preferences.getBoolean(KEY_AUTO_SEARCH_ONLINE, defaultValue = true)
        }

        val persistedSourceKey = preferences.getString(KEY_LYRICS_SOURCE)
        val persistedSource = LyricsSearchSource.fromKeyOrNull(persistedSourceKey)
        val legacySourceAllowsOnlineSearch =
            persistedSourceKey == null || (persistedSource in LyricsSearchSource.onlineSources)
        return legacySourceAllowsOnlineSearch && preferences.getBoolean(KEY_AUTO_SEARCH_ONLINE, defaultValue = true)
    }

    fun setAutoSearchOnlineEnabled(context: Context, enabled: Boolean) {
        val preferences = store(context)
        val persistedOrder = preferences.getString(KEY_LYRICS_SOURCE_ORDER)
        val persistedSources = deserializeLyricsSearchSources(persistedOrder)
        val legacySource = LyricsSearchSource.fromKeyOrNull(
            preferences.getString(KEY_LYRICS_SOURCE)
        )
        val hasPersistedSourceSelection =
            isRecognizedPersistedSourceOrder(persistedOrder, persistedSources) ||
            legacySource in LyricsSearchSource.onlineSources

        preferences.edit {
            putBoolean(KEY_AUTO_SEARCH_ONLINE, enabled)
            if (enabled && !hasPersistedSourceSelection) {
                putString(KEY_LYRICS_SOURCE_ORDER, "")
                putString(KEY_LYRICS_SOURCE, LyricsSearchSource.LOCAL_ONLY.key)
            }
        }
    }

    fun isAutoSaveLocalEnabled(context: Context): Boolean {
        return store(context).getBoolean(KEY_AUTO_SAVE_LOCAL, true)
    }

    fun setAutoSaveLocalEnabled(context: Context, enabled: Boolean) {
        store(context).setBoolean(KEY_AUTO_SAVE_LOCAL, enabled)
    }


    fun getContentDisplayMode(context: Context): LyricsContentDisplayMode {
        val value = store(context).getString(KEY_CONTENT_DISPLAY_MODE, LyricsContentDisplayMode.default.key)
        return LyricsContentDisplayMode.fromKey(value)
    }

    fun setContentDisplayMode(context: Context, mode: LyricsContentDisplayMode) {
        store(context).setString(KEY_CONTENT_DISPLAY_MODE, mode.key)
    }

    fun getScriptPreference(context: Context): LyricsScriptPreference {
        val value = store(context).getString(KEY_SCRIPT_PREFERENCE, LyricsScriptPreference.default.key)
        return LyricsScriptPreference.fromKey(value)
    }

    fun setScriptPreference(context: Context, preference: LyricsScriptPreference) {
        store(context).setString(KEY_SCRIPT_PREFERENCE, preference.key)
    }

    fun getLineDisplayMode(context: Context): LyricsLineDisplayMode {
        val value = store(context).getString(KEY_LINE_DISPLAY_MODE, LyricsLineDisplayMode.default.key)

        return LyricsLineDisplayMode.fromKey(value)
    }

    fun setLineDisplayMode(context: Context, mode: LyricsLineDisplayMode) {
        store(context).setString(KEY_LINE_DISPLAY_MODE, mode.key)
    }

    fun getSwitchAnimationMode(context: Context): LyricsSwitchAnimationMode {
        val value = store(context).getString(KEY_SWITCH_ANIMATION_MODE, LyricsSwitchAnimationMode.default.key)

        return LyricsSwitchAnimationMode.fromKey(value)
    }

    fun setSwitchAnimationMode(context: Context, mode: LyricsSwitchAnimationMode) {
        store(context).setString(KEY_SWITCH_ANIMATION_MODE, mode.key)
    }

    internal fun getInterludeSettings(context: Context): LyricsInterludeSettings {
        val preferences = store(context)
        return LyricsInterludeSettings(
            enabled = preferences.getBoolean(KEY_INTERLUDE_ANIMATION_ENABLED, false),
            minimumIntervalSeconds = preferences.getInt(
                KEY_INTERLUDE_MINIMUM_INTERVAL_SECONDS,
                LyricsInterludeSettings.DEFAULT_INTERVAL_SECONDS
            ).coerceAtLeast(LyricsInterludeSettings.MIN_INTERVAL_SECONDS)
        )
    }

    internal fun setInterludeAnimationEnabled(context: Context, enabled: Boolean) {
        store(context).setBoolean(KEY_INTERLUDE_ANIMATION_ENABLED, enabled)
    }

    internal fun setInterludeMinimumIntervalSeconds(context: Context, seconds: Int) {
        store(context).setInt(
            KEY_INTERLUDE_MINIMUM_INTERVAL_SECONDS,
            seconds.coerceAtLeast(LyricsInterludeSettings.MIN_INTERVAL_SECONDS)
        )
    }

    fun isWordByWordLyricsEnabled(context: Context): Boolean {
        return store(context).getBoolean(KEY_WORD_BY_WORD_LYRICS_ENABLED, false)
    }

    fun setWordByWordLyricsEnabled(context: Context, enabled: Boolean) {
        store(context).setBoolean(KEY_WORD_BY_WORD_LYRICS_ENABLED, enabled)
    }

    fun getWordByWordAnimationMode(context: Context): WordByWordAnimationMode =
        WordByWordAnimationMode.fromKey(store(context).getString(KEY_WORD_BY_WORD_ANIMATION_MODE))

    fun setWordByWordAnimationMode(context: Context, mode: WordByWordAnimationMode) {
        store(context).setString(KEY_WORD_BY_WORD_ANIMATION_MODE, mode.key)
    }

    fun hideUnsungWords(context: Context): Boolean = store(context).getBoolean(KEY_HIDE_UNSUNG_WORDS, false)

    fun setHideUnsungWords(context: Context, enabled: Boolean) {
        store(context).setBoolean(KEY_HIDE_UNSUNG_WORDS, enabled)
    }

    fun getSettings(context: Context): LyricsSettings {
        return LyricsSettings(
            lyricsSearchSources = getLyricsSearchSources(context),
            autoSearchOnline = isAutoSearchOnlineEnabled(context),
            autoSaveLocal = isAutoSaveLocalEnabled(context),
            contentDisplayMode = getContentDisplayMode(context),
            scriptPreference = getScriptPreference(context),
            lineDisplayMode = getLineDisplayMode(context),
            switchAnimationMode = getSwitchAnimationMode(context),
            wordByWordLyricsEnabled = isWordByWordLyricsEnabled(context),
            wordByWordAnimationMode = getWordByWordAnimationMode(context),
            hideUnsungWords = hideUnsungWords(context)
        )
    }

    private fun deserializeLyricsSearchSources(value: String?): List<LyricsSearchSource> {
        return value
            ?.split(LYRICS_SOURCE_SEPARATOR)
            .orEmpty()
            .map { it.trim() }
            .mapNotNull(LyricsSearchSource::fromKeyOrNull)
            .filter { it in LyricsSearchSource.onlineSources }
            .distinct()
    }

    private fun isRecognizedPersistedSourceOrder(
        value: String?,
        sources: List<LyricsSearchSource>
    ): Boolean = sources.isNotEmpty() || value?.isEmpty() == true
}
