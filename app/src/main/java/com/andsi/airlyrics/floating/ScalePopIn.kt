package com.andsi.airlyrics.floating

internal object ScalePopIn {
    const val DURATION_MS = 220L
    const val PEAK_SCALE = 1.06f
    private const val PEAK_MS = 160L
    private const val HIDDEN_START_SCALE = .35f

    fun scale(elapsedMs: Long, hideUnsungWords: Boolean, peak: Float = PEAK_SCALE): Float {
        if (elapsedMs !in (0L until DURATION_MS)) return 1f
        if (elapsedMs <= PEAK_MS) {
            val start = if (hideUnsungWords) HIDDEN_START_SCALE else 1f
            val progress = elapsedMs.toFloat() / PEAK_MS
            val easeOut = progress * (2f - progress)
            return start + ((peak - start) * easeOut)
        }
        val progress = (elapsedMs - PEAK_MS).toFloat() / (DURATION_MS - PEAK_MS)
        val settle = progress * progress * (3f - (2f * progress))
        return peak + ((1f - peak) * settle)
    }
}
