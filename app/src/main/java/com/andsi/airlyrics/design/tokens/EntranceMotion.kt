package com.andsi.airlyrics.design.tokens

import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

internal object EntranceMotion {
    val ease by lazy { PathInterpolator(0.22f, 1f, 0.36f, 1f) }
    val menu by lazy { PathInterpolator(0.2f, 1.45f, 0.35f, 1f) }
    val backdrop by lazy { PathInterpolator(0.2f, 0.9f, 0.1f, 1f) }

    private val samples = floatArrayOf(
        0f, .0617f, .2047f, .3798f, .5541f, .708f, .8325f, .9253f, .9888f, 1.0278f,
        1.0478f, 1.0542f, 1.0518f, 1.0446f, 1.0352f, 1.0256f, 1.0171f, 1.01f, 1.0047f, 1.0011f, 1f,
    )
    val panel = Interpolator { fraction ->
        val position = fraction * samples.lastIndex
        val i = position.toInt().coerceIn(0, samples.lastIndex - 1)
        samples[i] + ((samples[i + 1] - samples[i]) * (position - i))
    }

    val toast = Interpolator { fraction ->
        val seconds = fraction * AirUiTokens.Motion.SnackbarEnterMs / 1000.0
        val decay = 30.0 / 2
        val frequency = sqrt(600.0 - decay * decay)
        val phase = frequency * seconds
        if (fraction >= 1f) 1f else
            (1 - exp(-decay * seconds) * (cos(phase) + decay / frequency * sin(phase))).toFloat()
    }

    fun stagger(index: Int): Long = index.coerceIn(0, 7) * AirUiTokens.Motion.SearchStaggerMs
}
