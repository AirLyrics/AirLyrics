package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.BuildConfig
import com.andsi.airlyrics.core.text.ChineseText
import com.andsi.airlyrics.apple.AppleMusicSessionStore
import com.andsi.airlyrics.apple.AppleMusicWebClient
import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import com.andsi.airlyrics.lyrics.LyricsLookupException
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.display.conversionSegments
import com.andsi.airlyrics.lyrics.parser.LrcParser

import kotlinx.coroutines.runBlocking
import org.json.JSONObject

object AppleLyricsProvider : LyricsProvider {
    override val id = "apple"
    override val name = "Apple Music"
    override val supportsWordTiming = true

    private const val CACHE_LIMIT = 32
    private val cache = object : LinkedHashMap<String, LyricsProviderResult?>(CACHE_LIMIT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricsProviderResult?>) =
            size > CACHE_LIMIT
    }

    override fun cached(request: LyricsLookupRequest): LyricsProviderResult? =
        cache[key(request.title, request.artist, request.durationMs)]

    override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> = runCatching {
        request.cancellationToken?.throwIfCancellationRequested()
        val session = AppleMusicSessionStore.load(request.context)
            ?: throw LyricsLookupException(id, name, LyricsLookupErrorType.NeedCredential, "Apple Music is not signed in")
        val developerToken = runBlocking {
            AppleMusicWebClient.developerToken(request.context).getOrElse {
                throw LyricsLookupException(
                    id, name, LyricsLookupErrorType.NetworkError, it.message.orEmpty(), it,
                )
            }
        }
        val jsonText = withNativeLyricsCancellation(token = request.cancellationToken) { lookupId ->
            AppleLyricsNative.fetchLyricsJson(
                title = request.title,
                artist = request.artist,
                album = request.album,
                durationMs = request.durationMs,
                mediaUserToken = session.mediaUserToken,
                developerToken = developerToken,
                storefront = session.storefront,
                lookupId = lookupId,
            )
        }
        request.cancellationToken?.throwIfCancellationRequested()
        val result = parse(
            jsonText = jsonText,
            fallbackTitle = request.title,
            fallbackArtist = request.artist,
            fallbackAlbum = request.album,
            fallbackDurationMs = request.durationMs,
        )
        if (BuildConfig.DEBUG) {
            android.util.Log.d(
                "AirLyricsLyrics",
                "source=apple ok=${result != null} words=${result?.wordByWordLines?.size ?: 0}",
            )
        }
        cache[key(request.title, request.artist, request.durationMs)] = result
        result
    }.recoverCatching { error ->
        request.cancellationToken?.throwIfCancellationRequested()
        when (error) {
            is java.util.concurrent.CancellationException -> throw error
            is LyricsLookupException -> throw error
            else -> throw LyricsLookupException(
                id, name,
                if (error is LinkageError) LyricsLookupErrorType.NativeError else LyricsLookupErrorType.ParseError,
                "Failed to fetch Apple Music lyrics",
                error,
            )
        }
    }

    internal fun parse(
        jsonText: String,
        fallbackTitle: String,
        fallbackArtist: String,
        fallbackAlbum: String,
        fallbackDurationMs: Long,
    ): LyricsProviderResult? =
        parse(JSONObject(jsonText), fallbackTitle, fallbackArtist, fallbackAlbum, fallbackDurationMs)

    internal fun parse(
        json: JSONObject,
        fallbackTitle: String,
        fallbackArtist: String,
        fallbackAlbum: String,
        fallbackDurationMs: Long,
    ): LyricsProviderResult? {
        val errorType = json.optString("error_type").takeIf { it.isNotBlank() }
        if (!json.optBoolean("ok", false)) {
            if (errorType == "NotFound") return null
            val type = when (errorType) {
                "NetworkError" -> LyricsLookupErrorType.NetworkError
                "ParseError" -> LyricsLookupErrorType.ParseError
                "NativeError" -> LyricsLookupErrorType.NativeError
                "NeedCredential" -> LyricsLookupErrorType.NeedCredential
                "RateLimited" -> LyricsLookupErrorType.RateLimited
                else -> LyricsLookupErrorType.NativeError
            }
            throw LyricsLookupException(
                id, name, type,
                json.optString("error").takeIf { it.isNotBlank() }
                    ?: "Invalid Apple Music native response: error_type=$errorType",
            )
        }
        val lrc = json.optString("lrc").takeIf { it.isNotBlank() }
            ?: translatedLrc(json)
            ?: return null
        return LyricsProviderResult(
            providerId = id,
            providerName = name,
            lineLrc = lrc,
            translatedLrc = translatedLrc(json),
            wordByWordLines = parseWordByWord(json, json.optString("translated_lrc").takeIf { it.isNotBlank() }),
            matchedTitle = json.optString("title", fallbackTitle),
            matchedArtist = json.optString("artist", fallbackArtist),
            matchedAlbum = json.optString("album", fallbackAlbum),
            matchedDurationMs = json.optLong("duration_ms", fallbackDurationMs),
        )
    }

    private fun parseWordByWord(json: JSONObject, translatedLrc: String?): List<WordByWordLine> {
        val lines = json.optJSONArray("word_by_word") ?: return emptyList()
        val translations = LrcParser.parse(translatedLrc.orEmpty())
            .filterNot { it.isMetadata }
            .sortedBy { it.timeMs }
            .map { it.copy(text = normalizeCjkSpacing(it.text)) }

        data class Raw(
            val startMs: Long,
            val endMs: Long,
            val text: String,
            val segments: List<WordByWordSegment>,
            val hasTranslatedText: Boolean,
            val translatedText: String,
        )

        val raws = buildList {
            for (index in 0 until lines.length()) {
                val line = lines.optJSONObject(index) ?: continue
                val text = line.optString("text")
                if (text.isBlank()) continue
                val segmentsJson = line.optJSONArray("segments") ?: continue
                val segments = buildList {
                    for (segmentIndex in 0 until segmentsJson.length()) {
                        val segment = segmentsJson.optJSONObject(segmentIndex) ?: continue
                        val segmentText = segment.optString("text")
                        if (segmentText.isBlank()) continue
                        add(
                            WordByWordSegment(
                                text = segmentText,
                                startMs = segment.optLong("start_ms"),
                                endMs = segment.optLong("end_ms"),
                            ),
                        )
                    }
                }
                if (segments.isEmpty()) continue
                add(
                    Raw(
                        startMs = line.optLong("start_ms"),
                        endMs = line.optLong("end_ms"),
                        text = text,
                        segments = segments,
                        hasTranslatedText = line.has("translated_text"),
                        translatedText = if (line.isNull("translated_text")) ""
                            else normalizeCjkSpacing(line.optString("translated_text")),
                    ),
                )
            }
        }
        if (raws.isEmpty()) return emptyList()

        // A line the singer repeats often carries the translation only once (Apple keys each
        // occurrence separately). Reuse it when the sentence is identical after dropping the
        // performance echo and folding scripts, and only when every candidate agrees.
        fun comparisonKey(text: String): String = ChineseText.comparisonForm(text)
        val reusableTranslations = raws
            .mapNotNull { raw ->
                raw.translatedText.takeIf { it.isNotBlank() }
                    ?.let { comparisonKey(raw.text) to it }
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, values) -> values.distinct() }

        // Rust LRC timestamps truncate to 10ms. Legacy payloads are safe only when both
        // sides have a unique line in that bucket, including original lines without words.
        val translationsByTime = translations.groupBy { it.timeMs / 10 }
        val rawsByTime = raws.groupBy { it.startMs / 10 }
        val originalsByTime = LrcParser.parse(json.optString("lrc"))
            .filterNot { it.isMetadata }.groupBy { it.timeMs / 10 }

        return raws.map { raw ->
            val bucket = raw.startMs / 10
            val translatedText = if (raw.hasTranslatedText) raw.translatedText else {
                translationsByTime[bucket]?.singleOrNull()
                    ?.takeIf {
                        rawsByTime[bucket]?.size == 1 &&
                            originalsByTime[bucket]?.size == 1
                    }?.text
                    ?: reusableTranslations[comparisonKey(raw.text)]?.singleOrNull()
                    ?: ""
            }
            WordByWordLine(
                startMs = raw.startMs,
                endMs = raw.endMs,
                text = raw.text,
                segments = raw.segments,
                translatedText = translatedText,
                translatedSegments = if (translatedText.isNotBlank() && raw.endMs > raw.startMs) {
                    conversionSegments(translatedText, raw.segments).orEmpty()
                } else {
                    emptyList()
                },
            )
        }
    }

    private fun translatedLrc(json: JSONObject): String? =
        json.optString("translated_lrc")
            .takeIf { it.isNotBlank() }
            ?.let(::normalizeCjkSpacing)

    /** Apple sometimes leaves a space between Han characters; it looks wrong in a lyric line. */
    private fun normalizeCjkSpacing(text: String): String {
        if (text.isEmpty()) return text
        val builder = StringBuilder(text.length)
        text.forEachIndexed { index, character ->
            val betweenHan = character == ' ' && index > 0 && index < text.lastIndex &&
                isHan(text[index - 1]) && isHan(text[index + 1])
            if (!betweenHan) builder.append(character)
        }
        return builder.toString()
    }

    private fun isHan(character: Char): Boolean =
        character.code in 0x3400..0x9FFF || character.code in 0xF900..0xFAFF

    private fun key(title: String, artist: String, durationMs: Long) =
        "$title\u0000$artist\u0000$durationMs"
}
