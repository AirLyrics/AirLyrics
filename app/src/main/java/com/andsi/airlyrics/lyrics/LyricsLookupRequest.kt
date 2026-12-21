package com.andsi.airlyrics.lyrics

import com.andsi.airlyrics.core.model.LyricsSearchMode
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.core.model.WordLyricsSource
import android.content.Context

data class LyricsLookupRequest(
    val context: Context,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long,
    val cancellationToken: LyricsLookupCancellationToken? = null,
    val searchMode: LyricsSearchMode = LyricsSearchMode.Original,
    val originalSong: SongIdentity? = null,
    val spotifyTrackId: String? = null,
    val wantWords: Boolean = false,
    val wordSources: List<WordLyricsSource> = listOf(WordLyricsSource.NETEASE),
    val translationLanguageCode: String? = null,
)
