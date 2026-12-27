package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import com.andsi.airlyrics.lyrics.WordByWordLine
import org.json.JSONObject

internal data class NativeLyricsJsonResult(
    val ok: Boolean,
    val errorType: LyricsLookupErrorType,
    val errorTypeName: String?,
    val errorMessage: String?,
    val providerId: String,
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val lrc: String,
    val mergedLrc: String,
    val translatedLrc: String?,
    val untimedText: String? = null,
    val wordByWordLines: List<WordByWordLine> = emptyList(),
) {
    fun primaryLineLrc(allowTranslatedFallback: Boolean = false): String {
        return lrc
            .ifBlank { mergedLrc }
            .ifBlank { if (allowTranslatedFallback) translatedLrc.orEmpty() else "" }
    }
}

internal object NativeLyricsResultParser {
    fun parse(
        jsonText: String,
        defaultProviderId: String,
        fallbackTitle: String,
        fallbackArtist: String,
        fallbackAlbum: String,
        fallbackDurationMs: Long,
    ): NativeLyricsJsonResult =
        parse(JSONObject(jsonText), defaultProviderId, fallbackTitle, fallbackArtist, fallbackAlbum, fallbackDurationMs)

    fun parse(
        json: JSONObject,
        defaultProviderId: String,
        fallbackTitle: String,
        fallbackArtist: String,
        fallbackAlbum: String,
        fallbackDurationMs: Long,
    ): NativeLyricsJsonResult {
        val nativeErrorTypeName = json.optStringOrDefault("error_type", "").ifBlank { null }
        val lrc = json.optStringOrDefault("lrc", "")
        val merged = json.optStringOrDefault("merged_lrc", "")
        val translation = json.optStringOrDefault("translated_lrc", "").ifBlank { null }
        val primary = lrc.ifBlank { merged }
        val embedded = if ((defaultProviderId.removeSuffix("-rust") == "lrclib") && (translation == null)) {
            splitLrclibEmbeddedTranslations(primary)
        } else null
        val translatedLrc = embedded?.translatedLrc ?: translation
        val words = json.optJSONArray("word_by_word")?.let {
            parseNativeWordTimings(it, embedded?.originalLrc ?: primary, translatedLrc)
        }
        return NativeLyricsJsonResult(
            ok = json.optBoolean("ok", false),
            errorType = LyricsLookupErrorType.fromNativeName(nativeErrorTypeName),
            errorTypeName = nativeErrorTypeName,
            errorMessage = json.optStringOrDefault("error", "").ifBlank { null },
            providerId = json.optStringOrDefault("source", defaultProviderId),
            id = json.optStringOrDefault("id", ""),
            title = json.optStringOrDefault("title", fallbackTitle),
            artist = json.optStringOrDefault("artist", fallbackArtist),
            album = json.optStringOrDefault("album", fallbackAlbum),
            durationMs = json.optLong("duration_ms", fallbackDurationMs),
            lrc = embedded?.originalLrc ?: lrc,
            mergedLrc = merged,
            translatedLrc = translatedLrc,
            wordByWordLines = words.orEmpty(),
            untimedText = (json.opt("untimed_text") as? String)?.takeIf { it.isNotBlank() },
        )
    }

    private fun JSONObject.optStringOrDefault(
        name: String,
        defaultValue: String,
    ): String = if (isNull(name)) defaultValue else optString(name, defaultValue)
}
