package com.andsi.airlyrics.core.model

data class LyricsSettings(
    val lyricsSearchSources: List<LyricsSearchSource>,
    val autoSearchOnline: Boolean,
    val autoSaveLocal: Boolean,
    val contentDisplayMode: LyricsContentDisplayMode = LyricsContentDisplayMode.default,
    val scriptPreference: LyricsScriptPreference = LyricsScriptPreference.default,
    val lineDisplayMode: LyricsLineDisplayMode = LyricsLineDisplayMode.default,
    val switchAnimationMode: LyricsSwitchAnimationMode = LyricsSwitchAnimationMode.default,
    val wordByWordLyricsEnabled: Boolean = false,
    val wordByWordAnimationMode: WordByWordAnimationMode = WordByWordAnimationMode.CLASSIC,
    val hideUnsungWords: Boolean = false,
    val searchOptions: LyricsSearchOptions? = null,
) {
    val effectiveSearchOptions: LyricsSearchOptions
        get() = searchOptions ?: LyricsSearchOptions(
            words = if (wordByWordLyricsEnabled) LyricsSearchSource.onlineSources.toSet() else emptySet(),
        )
}

data class LyricsSearchOptions(
    val words: Set<LyricsSearchSource> = LyricsSearchSource.onlineSources.toSet(),
    val useSpotifyId: Boolean = true,
    val translation: MusixmatchTranslation = MusixmatchTranslation.APP,
    val wordSources: List<WordLyricsSource> = listOf(WordLyricsSource.NETEASE),
)

enum class WordLyricsSource(val key: String) {
    NETEASE("netease"), KUGOU("kugou"), QQ("qq")
}

enum class MusixmatchTranslation(val languageCode: String?) {
    APP(null), OFF(""), CHINESE("zh"), ENGLISH("en"), SPANISH("es")
}

internal data class LyricsInterludeSettings(
    val enabled: Boolean = false,
    val minimumIntervalSeconds: Int = DEFAULT_INTERVAL_SECONDS,
) {
    companion object {
        const val DEFAULT_INTERVAL_SECONDS = 9
        const val MIN_INTERVAL_SECONDS = 5
    }
}

enum class LyricsSearchSource(val key: String) {
    /** Persisted compatibility value. New UI models local-only behavior with [LyricsSettings.autoSearchOnline]. */
    LOCAL_ONLY("local_only"),
    NETEASE("netease"),
    MUSIXMATCH("musixmatch"),
    LRCLIB("lrclib"),
    SPICY("spicy"),
    APPLE("apple"),
    UNISON("unison");

    companion object {
        val onlineSources: List<LyricsSearchSource> = listOf(NETEASE, MUSIXMATCH, LRCLIB, SPICY, APPLE, UNISON)

        fun fromKeyOrNull(key: String?): LyricsSearchSource? {
            return entries.firstOrNull { it.key == key }
        }

    }
}

enum class LyricsContentDisplayMode(val key: String) {
    ORIGINAL_WITH_TRANSLATION("original_with_translation"),
    ORIGINAL_ONLY("original_only"),
    TRANSLATION_ONLY("translation_only"),
    TRANSLATION_WITH_ORIGINAL("translation_with_original");

    companion object {
        /** The stored "auto" value of earlier versions falls back here. */
        val default: LyricsContentDisplayMode = ORIGINAL_WITH_TRANSLATION

        fun fromKey(key: String?): LyricsContentDisplayMode {
            return entries.firstOrNull { it.key == key } ?: default
        }
    }
}

/**
 * Which copy to keep when a lyric ships the same sentence twice, once per script.
 *
 * The preference never rewrites a single line: [SIMPLIFIED] keeps the simplified copy of a
 * duplicate pair, [TRADITIONAL] keeps the traditional one, and [NONE] leaves both lines alone.
 * A lyric that only exists in traditional characters stays traditional.
 */
enum class LyricsScriptPreference(val key: String) {
    SIMPLIFIED("simplified"),
    TRADITIONAL("traditional"),
    NONE("none");

    companion object {
        val default: LyricsScriptPreference = NONE

        fun fromKey(key: String?): LyricsScriptPreference {
            return entries.firstOrNull { it.key == key } ?: default
        }
    }
}

enum class LyricsLineDisplayMode(val key: String) {
    CURRENT_ONLY("current_only"),
    PREVIOUS_AND_CURRENT("previous_and_current"),
    CURRENT_AND_NEXT("current_and_next"),
    PREVIOUS_CURRENT_NEXT("previous_current_next");

    companion object {
        val default: LyricsLineDisplayMode = CURRENT_ONLY

        fun fromKey(key: String?): LyricsLineDisplayMode {
            return entries.firstOrNull { it.key == key } ?: default
        }
    }
}

enum class LyricsSwitchAnimationMode(val key: String) {
    NONE("none"),
    FADE("fade"),
    SPICY("spicy");

    companion object {
        val default: LyricsSwitchAnimationMode = FADE

        fun fromKey(key: String?): LyricsSwitchAnimationMode {
            return entries.firstOrNull { it.key == key } ?: default
        }
    }
}

enum class WordByWordAnimationMode(val key: String) {
    CLASSIC("classic"),
    SPICY("spicy"),
    SCALE_POP_IN("scale_pop_in"),
    SIX_SEVEN("six_seven");

    internal val highlightsWholeWord: Boolean
        get() = when (this) {
            CLASSIC, SPICY -> false
            SCALE_POP_IN, SIX_SEVEN -> true
        }

    companion object {
        fun fromKey(key: String?): WordByWordAnimationMode = entries.firstOrNull { it.key == key } ?: CLASSIC
    }
}
