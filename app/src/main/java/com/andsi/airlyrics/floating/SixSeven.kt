package com.andsi.airlyrics.floating

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

internal data class SixSeven(val lift: Beat, val dip: Beat?) {
    fun swing(positionMs: Long): Float =
        lift.strength(positionMs) - (dip?.strength(positionMs) ?: 0f)

    data class Beat(val startMs: Long, val endMs: Long) {
        fun strength(positionMs: Long): Float {
            if (positionMs !in (startMs until endMs)) return 0f
            val elapsed = positionMs - startMs
            val duration = endMs - startMs
            if ((duration >= LONG_NOTE_MS) && (elapsed >= SWING_MS)) {
                return .55f * pulse(elapsed - SWING_MS, SWING_MS)
            }
            val amplitude = (duration / FULL_AMPLITUDE_MS).coerceAtMost(1f)
            return amplitude * pulse(elapsed, minOf(duration, SWING_MS))
        }

        private fun pulse(elapsed: Long, duration: Long): Float {
            if (elapsed >= duration) return 0f
            // Allow four alternating peaks plus half a swing to settle. Short syllables skip the later peaks.
            val halfPeriod = (duration / 4.5f).coerceAtLeast(MIN_HALF_PERIOD_MS)
            val peak = minOf(duration * .35f, halfPeriod)
            if (elapsed < peak) return smoothStep(elapsed / peak)

            // Sample the spring from the peak so seeking and continuous playback land on the same frame.
            val angle = (elapsed - peak) * (PI / halfPeriod)
            val spring = exp(-DECAY * angle) * (cos(angle) + (DECAY * sin(angle)))
            val fadeMs = minOf(duration - peak, halfPeriod * .5f)
            val remaining = ((duration - elapsed) / fadeMs).coerceAtMost(1f)
            return spring.toFloat() * smoothStep(remaining)
        }

        private fun smoothStep(t: Float) = t * t * (3f - (2f * t))
    }

    private companion object {
        const val SWING_MS = 500L
        const val LONG_NOTE_MS = 2 * SWING_MS
        const val FULL_AMPLITUDE_MS = 200f
        const val MIN_HALF_PERIOD_MS = 90f
        const val DECAY = .13
    }
}
