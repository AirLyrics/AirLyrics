package com.andsi.airlyrics.lyrics.providers

object SpicyLyricsNative {
    init { LyricsNativeLibrary.ensureLoaded() }
    external fun fetchLyricsBySpotifyIdJson(spotifyTrackId: String, title: String, artist: String, album: String, durationMs: Long, key: String, lookupId: Long): String
    external fun fetchLyricsJson(title: String, artist: String, album: String, durationMs: Long, key: String, lookupId: Long): String
    external fun fetchLyricsForSearchJson(title: String, artist: String, album: String, durationMs: Long, key: String, lookupId: Long, international: Boolean, wantWords: Boolean = true): String
}
