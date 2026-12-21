package com.andsi.airlyrics.ui.pages.settings

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.widget.SwitchCompat
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withSave
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.WordLyricsSource
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.design.tokens.EntranceMotion
import com.andsi.airlyrics.ui.components.panelSwitch
import com.andsi.airlyrics.ui.components.smallHint
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorAccentText
import com.andsi.airlyrics.ui.theme.colorCard
import kotlin.math.abs
import kotlin.math.roundToInt

@SuppressLint("ViewConstructor")
internal class WordSourceOrder(
    private val host: MainUiHost,
    initial: List<WordLyricsSource>,
    save: (List<WordLyricsSource>) -> Unit,
) : LinearLayout(host) {
    private var selected = initial
    private var motion: ValueAnimator? = null
    private var pending: SourceRow? = null
    private val rows = WordLyricsSource.entries.associateWith { source ->
        val title = host.getString(source.title())
        val control = panelSwitch(host, title, source in initial) { enabled ->
            selected = if (enabled) selected + source else selected - source
            save(selected)
            arrange(source)
        }
        SourceRow(control, title)
    }

    init {
        orientation = VERTICAL
        addView(smallHint(host, host.getString(R.string.ui_word_sources)))
        rows.values.forEach { addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
        arrange(null)
    }

    private fun arrange(changed: WordLyricsSource?) {
        motion?.removeAllListeners()
        motion?.cancel()
        motion = null
        pending = if ((changed != null) && isLaidOut && isShown && ValueAnimator.areAnimatorsEnabled()) {
            rows.getValue(changed)
        } else null
        val order = selected + WordLyricsSource.entries.filterNot { it in selected }
        order.forEachIndexed { index, source ->
            val row = rows.getValue(source)
            row.startY = row.y
            val ranked = index < selected.size
            val rank = if (ranked) index + 1 else 0
            row.label.bind(row.control, rank, animate = pending != null)
            if ((row === pending) && (row.control.alpha == 1f)) row.control.alpha = 0.9f
            row.control.isEnabled = !ranked || (selected.size > 1)
            row.startAlpha = row.control.alpha
            bringChildToFront(row)
        }
        if (pending == null) settle()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val active = pending ?: return
        pending = null
        rows.values.forEach { row ->
            row.translationZ = if (row === active) 1f else 0f
            row.surface.setColor(host.colorCard)
        }
        val base = host.colorCard
        val highlight = ColorUtils.blendARGB(base, host.colorAccent, 0.12f)
        motion = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = AirUiTokens.Motion.LyricsSourceReorderMs
            interpolator = null
            val delay = AirUiTokens.Motion.MenuStaggerMs.toFloat() / duration
            addUpdateListener {
                val time = it.animatedFraction
                val lead = EntranceMotion.ease.getInterpolation(time)
                val follow = EntranceMotion.ease.getInterpolation(((time - delay) / (1f - delay)).coerceAtLeast(0f))
                active.move(lead, time)
                active.alpha = 1f
                val emphasis = 1f - abs((time * 2f) - 1f)
                active.surface.setColor(ColorUtils.blendARGB(base, highlight, emphasis))
                val halfHeight = active.height / 2f
                val activeCenter = active.y + halfHeight
                for (row in rows.values) {
                    if (row === active) continue
                    row.move(follow, time)
                    val center = row.y + (row.height / 2f)
                    val clearance = abs(center - activeCenter) - halfHeight
                    row.alpha = (clearance / (row.control.lineHeight / 2f)).coerceIn(0f, 1f)
                }
            }
            doOnEnd { settle() }
        }
        motion?.start()
    }

    private fun settle() {
        pending = null
        motion = null
        rows.values.forEach {
            it.alpha = 1f
            it.translationY = 0f
            it.translationZ = 0f
            it.control.alpha = 1f
            it.label.finish(it.control)
            it.surface.setColor(host.colorCard)
        }
    }

    override fun onDetachedFromWindow() {
        motion?.cancel()
        settle()
        super.onDetachedFromWindow()
    }

    private inner class SourceRow(val control: SwitchCompat, title: String) : FrameLayout(host) {
        val label = RankLabel(title, host.colorAccentText)
        var startY = 0f
        var startAlpha = 1f
        val surface = GradientDrawable().apply {
            cornerRadius = host.dp(AirUiTokens.Radius.Sm).toFloat()
            setColor(host.colorCard)
        }

        init {
            background = surface
            outlineProvider = null
            addView(control, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        fun move(progress: Float, time: Float) {
            label.frame(control, time)
            translationY = (startY - top) * (1f - progress)
            control.alpha = startAlpha + ((1f - startAlpha) * progress)
        }
    }
}

private class RankLabel(private val title: String, private val accent: Int) : ReplacementSpan() {
    private val digits = WordLyricsSource.entries.indices.map { (it + 1).toString() }
    private val sizes = FloatArray(digits.size)
    private val initial = FloatArray(digits.size)
    private val bounce = OvershootInterpolator(2.4f)
    private var startInset = 0f
    private var inset = 0f
    private var endInset = 0f
    private var rank = 0
    private var animating = false

    fun bind(control: SwitchCompat, next: Int, animate: Boolean) {
        if ((next == rank) && !animating) return
        val label = if (next == 0) title else "$next  $title"
        val paint = control.paint
        val width = control.width - control.compoundPaddingLeft - control.compoundPaddingRight
        animating = animate && (control.layoutDirection == View.LAYOUT_DIRECTION_LTR) &&
            (control.lineCount == 1) && (paint.measureText(label) <= width)
        startInset = inset
        sizes.copyInto(initial)
        rank = next
        endInset = if (next == 0) 0f else paint.measureText("$next  ")
        if (animating) {
            control.text = SpannableString(label).apply { setSpan(this@RankLabel, 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        } else {
            control.text = label
            reset()
        }
    }

    fun frame(control: SwitchCompat, time: Float) {
        if (!animating) return
        val enter = bounce.getInterpolation(((time - 0.22f) / 0.78f).coerceIn(0f, 1f))
        val exit = (1f - (time / 0.28f)).coerceAtLeast(0f)
        for (i in sizes.indices) {
            sizes[i] = if ((i + 1) == rank) initial[i] + ((1f - initial[i]) * enter) else initial[i] * exit
        }
        val shift = if (rank == 0) 1f - exit else EntranceMotion.ease.getInterpolation(time)
        inset = startInset + ((endInset - startInset) * shift)
        control.invalidate()
    }

    fun finish(control: SwitchCompat) {
        if (!animating) return
        control.text = control.text.toString()
        reset()
    }

    private fun reset() {
        animating = false
        inset = endInset
        sizes.fill(0f)
        if (rank > 0) sizes[rank - 1] = 1f
    }

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        paint.getFontMetricsInt(fm)
        return paint.measureText(text, start, end).roundToInt()
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        canvas.drawText(title, x + inset, y.toFloat(), paint)
        val original = paint.color
        val centerY = y + ((paint.ascent() + paint.descent()) / 2f)
        for (i in sizes.indices) {
            val size = sizes[i]
            if (size <= 0f) continue
            val centerX = x + (paint.measureText(digits[i]) / 2f)
            val lift = 1f - size
            paint.color = ColorUtils.blendARGB(original, accent, (abs(lift) * 5f).coerceAtMost(1f))
            canvas.withSave {
                translate(0f, paint.textSize * lift)
                rotate(-18f * lift, centerX, centerY)
                scale(size, size, centerX, centerY)
                drawText(digits[i], x, y.toFloat(), paint)
            }
        }
        paint.color = original
    }
}

private fun WordLyricsSource.title() = when (this) {
    WordLyricsSource.NETEASE -> R.string.ui_netease_cloud_music
    WordLyricsSource.QQ -> R.string.provider_qq_music
    WordLyricsSource.KUGOU -> R.string.provider_kugou
}
