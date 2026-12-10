package com.andsi.airlyrics.lyrics.storage

import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.UnisonLyricsOrigin

internal data class LyricsIndexEntry(
    val key: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val lyricsTextFile: String,
    val wordByWordFile: String = "",
    val provenance: String,
    val providerId: String,
    val wordByWordProviderId: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val matchedTitle: String = "",
    val matchedArtist: String = "",
    val matchedDurationMs: Long = 0L,
    val isUntimed: Boolean = false,
    val untimedTranslation: String? = null,
    val unisonOrigin: UnisonLyricsOrigin? = null,
    val wordByWordUnisonOrigin: UnisonLyricsOrigin? = null,
)

internal fun LyricsIndexEntry.toSongIdentity(): SongIdentity {
    return SongIdentity(
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs
    )
}

internal fun LyricsIndexEntry.matchesTitleArtistAndDurationIfKnown(identity: SongIdentity): Boolean {
    return toSongIdentity().matchesTitleArtistAndDurationIfKnown(identity)
}

internal fun LyricsIndexEntry.matchesTitleAndArtist(identity: SongIdentity): Boolean {
    return toSongIdentity().matchesTitleAndArtist(identity)
}
