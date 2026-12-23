package com.andsi.airlyrics.lyrics

data class WordByWordLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val segments: List<WordByWordSegment> = emptyList(),
    val isBackground: Boolean = false,
    val translatedText: String = "",
    val translatedSegments: List<WordByWordSegment> = emptyList(),
    val isLineOnly: Boolean = false,
)

data class WordByWordSegment(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)
