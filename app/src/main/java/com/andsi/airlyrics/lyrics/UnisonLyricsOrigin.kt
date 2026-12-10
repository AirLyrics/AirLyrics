package com.andsi.airlyrics.lyrics

import com.andsi.airlyrics.core.model.LyricsAttribution
import com.andsi.airlyrics.core.model.LyricsCredit

data class UnisonLyricsOrigin(
    val versionId: Long,
    val videoId: String,
    val submitterKeyId: String,
    val submitterName: String,
) {
    init {
        require((versionId > 0) && VIDEO_ID.matches(videoId))
        require(SUBMITTER_KEY.matches(submitterKeyId) && submitterName.isNotBlank())
    }

    internal fun attribution(title: String): LyricsAttribution = LyricsAttribution(
        provider = title,
        credits = listOf(LyricsCredit(submitterName, "$BASE_URL/curator/$submitterKeyId")),
        providerUrl = "$BASE_URL/song/$videoId",
    )

    private companion object {
        const val BASE_URL = "https://unison.betterlyrics.org"
        val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
        val SUBMITTER_KEY = Regex("[0-9a-fA-F]{64}")
    }
}

internal fun lyricsAttribution(
    unisonOrigin: UnisonLyricsOrigin?,
    access: LyricsAccess?,
    unisonTitle: () -> String,
): LyricsAttribution? = unisonOrigin?.attribution(unisonTitle()) ?: access?.attribution
