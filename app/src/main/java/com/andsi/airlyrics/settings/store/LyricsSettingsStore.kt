package com.andsi.airlyrics.settings.store

import android.content.Context
import android.content.SharedPreferences
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.core.model.LyricsSearchOptions
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.MusixmatchTranslation
import com.andsi.airlyrics.core.model.WordLyricsSource
import com.andsi.airlyrics.core.model.LyricsSettings
import com.andsi.airlyrics.core.model.LyricsInterludeSettings
import com.andsi.airlyrics.core.prefs.PreferenceStore
import com.andsi.airlyrics.core.prefs.prefs

object LyricsSettingsStore {
    private const val PREFS_NAME = "lyrics_settings"
    private const val KEY_LYRICS_SOURCE_ORDER = "lyrics_source_order"
    // Legacy single-source key. Keep it as a migration input and downgrade-compatible mirror.
    private const val KEY_LYRICS_SOURCE = "lyrics_source"
    private const val LYRICS_SOURCE_SEPARATOR = ","
    private const val KEY_AUTO_SEARCH_ONLINE = "auto_search_online"
    private const val KEY_AUTO_SAVE_LOCAL = "auto_save_local"
    private const val KEY_WORD_FETCH_SOURCES = "word_fetch_sources"
    private const val KEY_SPICY_USE_SPOTIFY_ID = "spicy_use_spotify_id"
    private const val KEY_MUSIXMATCH_TRANSLATION = "musixmatch_translation"
    private const val KEY_NETEASE_WORD_ORDER = "netease_word_order"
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

    private data class SearchSettings(
        val sources: List<LyricsSearchSource>,
        val autoSearchOnline: Boolean,
    )

    private fun searchSettings(context: Context): SearchSettings {
        val preferences = store(context)
        val enabled = preferences.getBoolean(KEY_AUTO_SEARCH_ONLINE, defaultValue = true)
        val order = preferences.getString(KEY_LYRICS_SOURCE_ORDER)
        val sources = deserializeLyricsSearchSources(order)
        if ((order == "") || sources.isNotEmpty()) return SearchSettings(sources, enabled)

        val legacyKey = preferences.getString(KEY_LYRICS_SOURCE) ?: return SearchSettings(emptyList(), enabled)
        val legacySource = LyricsSearchSource.fromKeyOrNull(legacyKey)
            ?.takeIf { it in LyricsSearchSource.onlineSources }
        return SearchSettings(listOfNotNull(legacySource), enabled && legacySource != null)
    }

    private fun saveSearchSettings(context: Context, settings: SearchSettings) {
        store(context).editPreservingWordFetch {
            putBoolean(KEY_AUTO_SEARCH_ONLINE, settings.autoSearchOnline)
            putString(KEY_LYRICS_SOURCE_ORDER, settings.sources.joinToString(LYRICS_SOURCE_SEPARATOR) { it.key })
            putString(KEY_LYRICS_SOURCE, settings.sources.firstOrNull()?.key ?: LyricsSearchSource.LOCAL_ONLY.key)
        }
    }

    fun getLyricsSearchSources(context: Context): List<LyricsSearchSource> = searchSettings(context).sources

    fun setLyricsSearchSources(context: Context, lyricsSearchSources: List<LyricsSearchSource>) {
        val sources = lyricsSearchSources.asSequence()
            .filter { it in LyricsSearchSource.onlineSources }
            .distinct()
            .toList()
        saveSearchSettings(context, searchSettings(context).copy(sources = sources))
    }

    fun isAutoSearchOnlineEnabled(context: Context): Boolean = searchSettings(context).autoSearchOnline

    fun setAutoSearchOnlineEnabled(context: Context, enabled: Boolean) {
        if (enabled && searchSettings(context).sources.isEmpty()) {
            saveSearchSettings(context, SearchSettings(emptyList(), autoSearchOnline = true))
        } else {
            store(context).setBoolean(KEY_AUTO_SEARCH_ONLINE, enabled)
        }
    }

    fun isAutoSaveLocalEnabled(context: Context): Boolean {
        return store(context).getBoolean(KEY_AUTO_SAVE_LOCAL, true)
    }

    fun setAutoSaveLocalEnabled(context: Context, enabled: Boolean) {
        store(context).setBoolean(KEY_AUTO_SAVE_LOCAL, enabled)
    }


    fun getContentDisplayMode(context: Context): LyricsContentDisplayMode {
        val value = store(context).getString(KEY_CONTENT_DISPLAY_MODE, LyricsContentDisplayMode.ORIGINAL_ONLY.key)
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
            enabled = preferences.getBoolean(KEY_INTERLUDE_ANIMATION_ENABLED, defaultValue = true),
            minimumIntervalSeconds = preferences.getInt(
                KEY_INTERLUDE_MINIMUM_INTERVAL_SECONDS,
                LyricsInterludeSettings.DEFAULT_INTERVAL_SECONDS,
            ).coerceAtLeast(LyricsInterludeSettings.MIN_INTERVAL_SECONDS),
        )
    }

    internal fun setInterludeAnimationEnabled(context: Context, enabled: Boolean) {
        store(context).setBoolean(KEY_INTERLUDE_ANIMATION_ENABLED, enabled)
    }

    internal fun setInterludeMinimumIntervalSeconds(context: Context, seconds: Int) {
        store(context).setInt(
            KEY_INTERLUDE_MINIMUM_INTERVAL_SECONDS,
            seconds.coerceAtLeast(LyricsInterludeSettings.MIN_INTERVAL_SECONDS),
        )
    }

    fun isWordByWordLyricsEnabled(context: Context): Boolean {
        return store(context).getBoolean(KEY_WORD_BY_WORD_LYRICS_ENABLED, defaultValue = true)
    }

    fun setWordByWordLyricsEnabled(context: Context, enabled: Boolean) {
        store(context).editPreservingWordFetch {
            putBoolean(KEY_WORD_BY_WORD_LYRICS_ENABLED, enabled)
        }
    }

    fun getWordByWordAnimationMode(context: Context): WordByWordAnimationMode =
        WordByWordAnimationMode.fromKey(store(context).getString(KEY_WORD_BY_WORD_ANIMATION_MODE))

    fun setWordByWordAnimationMode(context: Context, mode: WordByWordAnimationMode) {
        store(context).setString(KEY_WORD_BY_WORD_ANIMATION_MODE, mode.key)
    }

    fun hideUnsungWords(context: Context): Boolean = store(context).getBoolean(KEY_HIDE_UNSUNG_WORDS, defaultValue = true)

    fun setHideUnsungWords(context: Context, enabled: Boolean) {
        store(context).setBoolean(KEY_HIDE_UNSUNG_WORDS, enabled)
    }

    private fun PreferenceStore.wordFetchSources(): Set<LyricsSearchSource> {
        if (contains(KEY_WORD_FETCH_SOURCES)) {
            val keys = getStringSet(KEY_WORD_FETCH_SOURCES)
            return LyricsSearchSource.onlineSources.filterTo(mutableSetOf()) { it.key in keys }
        }
        val fresh = !contains(KEY_LYRICS_SOURCE_ORDER) && !contains(KEY_LYRICS_SOURCE)
        return if (getBoolean(KEY_WORD_BY_WORD_LYRICS_ENABLED, defaultValue = fresh)) {
            LyricsSearchSource.onlineSources.toSet()
        } else emptySet()
    }

    private fun PreferenceStore.editPreservingWordFetch(update: SharedPreferences.Editor.() -> Unit) {
        edit {
            if (!contains(KEY_WORD_FETCH_SOURCES)) {
                putStringSet(KEY_WORD_FETCH_SOURCES, wordFetchSources().mapTo(mutableSetOf()) { it.key })
            }
            update()
        }
    }

    fun getSearchOptions(context: Context): LyricsSearchOptions {
        val preferences = store(context)
        val language = preferences.getString(KEY_MUSIXMATCH_TRANSLATION)
        val order = preferences.getString(KEY_NETEASE_WORD_ORDER, WordLyricsSource.KUGOU.key)
            .orEmpty()
            .splitToSequence(LYRICS_SOURCE_SEPARATOR)
            .mapNotNull { key -> WordLyricsSource.entries.firstOrNull { it.key == key } }
            .distinct()
            .toList()
        return LyricsSearchOptions(
            words = preferences.wordFetchSources(),
            useSpotifyId = preferences.getBoolean(KEY_SPICY_USE_SPOTIFY_ID, defaultValue = true),
            translation = MusixmatchTranslation.entries.firstOrNull { it.languageCode == language }
                ?: MusixmatchTranslation.APP,
            wordSources = order.ifEmpty { listOf(WordLyricsSource.NETEASE) },
        )
    }

    fun setSearchOptions(context: Context, options: LyricsSearchOptions) {
        store(context).edit {
            putStringSet(KEY_WORD_FETCH_SOURCES, options.words.mapTo(mutableSetOf()) { it.key })
            putBoolean(KEY_SPICY_USE_SPOTIFY_ID, options.useSpotifyId)
            putString(KEY_MUSIXMATCH_TRANSLATION, options.translation.languageCode)
            val order = options.wordSources.asSequence().distinct().joinToString(LYRICS_SOURCE_SEPARATOR) { it.key }
            putString(KEY_NETEASE_WORD_ORDER, order)
        }
    }

    fun getSettings(context: Context): LyricsSettings {
        val (sources, autoSearchOnline) = searchSettings(context)
        return LyricsSettings(
            lyricsSearchSources = sources,
            autoSearchOnline = autoSearchOnline,
            autoSaveLocal = isAutoSaveLocalEnabled(context),
            contentDisplayMode = getContentDisplayMode(context),
            scriptPreference = getScriptPreference(context),
            lineDisplayMode = getLineDisplayMode(context),
            switchAnimationMode = getSwitchAnimationMode(context),
            wordByWordLyricsEnabled = isWordByWordLyricsEnabled(context),
            wordByWordAnimationMode = getWordByWordAnimationMode(context),
            hideUnsungWords = hideUnsungWords(context),
            searchOptions = getSearchOptions(context),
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
}
