package com.andsi.airlyrics.core.model

import kotlin.math.roundToInt

data class FloatingLyricsStyle(
    val presetName: String,
    val textSizeSp: Float,
    val textColor: Int,
    val wordByWordHighlightColor: Int,
    val shadowColor: Int,
    val shadowRadius: Float,
    val backgroundEnabled: Boolean,
    val backgroundColor: Int,
    val backgroundAlpha: Int,
    val cornerRadiusDp: Int,
    val paddingHorizontalDp: Int,
    val paddingVerticalDp: Int,
    val maxWidthPercent: Int,
    val gravity: Int,
    val fontFamily: FloatingLyricsFontFamily = FloatingLyricsFontFamily.SYSTEM_DEFAULT,
    val fontWeight: Int = FloatingLyricsFontWeight.DEFAULT,
    val glow: LyricsGlowStyle = LyricsGlowStyle(),
    val backgroundBlurPercent: Int = 0,
    val customFontId: String? = null,
    val rotationDegrees: Int = FloatingLyricsRotation.DEFAULT_DEGREES,
) {
    internal val layout: FloatingLyricsLayout
        get() = FloatingLyricsLayout(
            maxWidthPercent, paddingHorizontalDp, paddingVerticalDp, cornerRadiusDp, rotationDegrees,
        )

    val fontId: String
        get() = if (fontFamily == FloatingLyricsFontFamily.CUSTOM) {
            customFontId ?: FloatingLyricsFontFamily.CUSTOM.key
        } else fontFamily.key
}

internal data class FloatingLyricsLayout(
    val maxWidthPercent: Int,
    val paddingHorizontalDp: Int,
    val paddingVerticalDp: Int,
    val cornerRadiusDp: Int,
    val rotationDegrees: Int,
) {
    val isAxisAligned: Boolean
        get() = (rotationDegrees % 90) == 0

    companion object {
        fun width(available: Int, percent: Int): Int =
            (available * percent.coerceIn(45, 100) / 100f).roundToInt().coerceAtLeast(1)
    }
}

internal object FloatingLyricsRotation {
    const val MIN_DEGREES = -180
    const val MAX_DEGREES = 180
    const val DEFAULT_DEGREES = 0

    fun normalize(degrees: Int): Int = degrees.coerceIn(MIN_DEGREES, MAX_DEGREES)
}

internal object FloatingLyricsTextSize {
    const val MIN_SP = 4
    const val MAX_SP = 56
    const val DEFAULT_SP = 18f

    fun normalize(sizeSp: Float): Float =
        if (sizeSp.isNaN()) DEFAULT_SP else sizeSp.coerceIn(MIN_SP.toFloat(), MAX_SP.toFloat())
}

enum class FloatingLyricsFontFamily(val key: String) {
    SYSTEM_DEFAULT("system_default"),
    SERIF("serif"),
    ROUNDED("swei_gothic_sc"),
    HANDWRITING("wenkai"),
    CUSTOM("custom");

    companion object {
        fun fromKey(key: String?): FloatingLyricsFontFamily {
            return entries.firstOrNull { it.key == key } ?: SYSTEM_DEFAULT
        }
    }
}

object FloatingLyricsFontWeight {
    const val MIN = 100
    const val MAX = 900
    const val STEP = 100
    const val DEFAULT = 400
    const val LEVEL_MIN = 1
    const val LEVEL_MAX = 9
    const val LEVEL_STEP = 1

    fun normalize(weight: Int): Int {
        val clamped = weight.coerceIn(MIN, MAX)
        return ((clamped + STEP / 2) / STEP * STEP).coerceIn(MIN, MAX)
    }

    fun toLevel(weight: Int): Int = normalize(weight) / STEP

    fun fromLevel(level: Int): Int = level.coerceIn(LEVEL_MIN, LEVEL_MAX) * STEP
}

sealed class FloatingLyricsPreset(val key: String) {
    data object Clean : FloatingLyricsPreset("subtitle")
    data object Vinyl : FloatingLyricsPreset("bubble")
    data object Recommended : FloatingLyricsPreset("recommended")
    data class Saved(val number: Int) : FloatingLyricsPreset("$SAVED_PREFIX$number")

    companion object {
        private const val SAVED_PREFIX = "saved_"

        fun fromKey(key: String?): FloatingLyricsPreset = when (key) {
            Clean.key -> Clean
            Vinyl.key -> Vinyl
            Recommended.key -> Recommended
            else -> key?.removePrefix(SAVED_PREFIX)?.toIntOrNull()
                ?.takeIf { it > 0 }?.let(::Saved)?.takeIf { it.key == key } ?: Vinyl
        }
    }
}
