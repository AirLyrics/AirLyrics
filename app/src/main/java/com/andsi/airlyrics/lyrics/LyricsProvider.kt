package com.andsi.airlyrics.lyrics

interface LyricsProvider {
    val id: String
    val name: String
    @Suppress("SameReturnValue")
    val supportsWordTiming: Boolean get() = false
    @Suppress("SameReturnValue")
    val continueOnFailure: Boolean get() = false

    fun cached(request: LyricsLookupRequest): LyricsProviderResult? = null

    fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?>
}
