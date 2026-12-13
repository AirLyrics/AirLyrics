package com.andsi.airlyrics.lyrics

data class LyricsProviderResult(
    val providerId: String,
    val providerName: String,
    val lineLrc: String,
    val translatedLrc: String? = null,
    val wordByWordLines: List<WordByWordLine> = emptyList(),
    val matchedTitle: String = "",
    val matchedArtist: String = "",
    val matchedAlbum: String = "",
    val matchedDurationMs: Long = 0L,
    val access: LyricsAccess? = null,
    val manualLocal: Boolean = false,
    val selectedManually: Boolean = false,
    val pendingSpicyLyrics: PendingSpicyLyrics? = null,
    val untimedLyrics: UntimedLyrics? = null,
    val unisonOrigin: UnisonLyricsOrigin? = null,
) {
    init {
        require(untimedLyrics == null || (lineLrc.isEmpty() && translatedLrc.isNullOrEmpty() && wordByWordLines.isEmpty())) {
            "Untimed text cannot contain timed tracks"
        }
    }
    val isUntimed: Boolean get() = untimedLyrics != null
    val precision: LyricsPrecision get() = when {
        isUntimed -> LyricsPrecision.TEXT
        wordByWordLines.any { it.segments.isNotEmpty() } -> LyricsPrecision.WORD
        else -> LyricsPrecision.LINE
    }
    val storageText: String get() = untimedLyrics?.text
        ?: com.andsi.airlyrics.lyrics.parser.LrcParser.mergeOriginalAndTranslationForStorage(lineLrc, translatedLrc)
}

internal fun LyricsProviderResult.hasUsableLyrics(): Boolean {
    return untimedLyrics?.hasContent == true || lineLrc.isNotBlank() || !translatedLrc.isNullOrBlank()
}

data class PendingSpicyLyrics(val raw: String, val searchKey: String, val fetchedAtMs: Long)
