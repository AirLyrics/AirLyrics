package com.andsi.airlyrics.app.host

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.EditText
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withTranslation
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.design.tokens.EntranceMotion
import com.andsi.airlyrics.ui.components.enableSoftPressFeedback
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorCard
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong
import kotlin.math.abs

@SuppressLint("ViewConstructor")
internal class TimecodeToggle(
    private val host: MainActivityUiHost,
    private val sheet: ViewGroup,
    private val onProgress: (Float) -> Unit,
) : View(host) {
    private val clock = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.9f
        strokeCap = Paint.Cap.ROUND
    }
    private val circle = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private var motion: ValueAnimator? = null
    private var progress = 0f
    private var hint: View? = null
    private val hoverHint = Runnable { if (isHovered && isEnabled) showHint() }
    private val dismissHint = Runnable { hideHint() }

    init {
        isFocusable = true
        minimumWidth = host.dp(AirUiTokens.Layout.IconTouchSize)
        minimumHeight = minimumWidth
        background = circle
        enableSoftPressFeedback()
        showTimes(shown = false, animate = false)
        setOnLongClickListener {
            showHint()
            true
        }
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name

    private fun showHint() {
        if (!isAttachedToWindow || !isLaidOut || !isEnabled) return
        hideHint(animate = false)
        val anchor = Rect()
        getDrawingRect(anchor)
        sheet.offsetDescendantRectToMyCoords(this, anchor)
        val bubble = TimecodeHint(host, contentDescription, sheet.width)
        val gap = host.dp(AirUiTokens.Space.Sm)
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val start = if (rtl) anchor.left else anchor.right - bubble.width
        val left = start.coerceIn(gap, sheet.width - gap - bubble.width)
        val top = (anchor.top - gap - bubble.height).coerceAtLeast(0)
        bubble.offsetLeftAndRight(left)
        bubble.offsetTopAndBottom(top)
        sheet.overlay.add(bubble)
        hint = bubble
        if (ValueAnimator.areAnimatorsEnabled()) {
            bubble.pivotX = (anchor.centerX() - left).toFloat()
            bubble.pivotY = bubble.height.toFloat()
            bubble.scaleX = AirUiTokens.Motion.InputDialogClosedScale
            bubble.scaleY = bubble.scaleX
            bubble.alpha = 0f
            bubble.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setInterpolator(EntranceMotion.ease).setDuration(AirUiTokens.Motion.PressUpMs).start()
        }
        if (!isPressed && !isHovered) postDelayed(dismissHint, 2500L)
    }

    private fun hideHint(animate: Boolean = true) {
        removeCallbacks(hoverHint)
        removeCallbacks(dismissHint)
        val bubble = hint ?: return
        bubble.animate().cancel()
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            bubble.animate().alpha(0f).setDuration(AirUiTokens.Layout.FastFadeMs).withEndAction {
                sheet.overlay.remove(bubble)
                if (hint === bubble) hint = null
            }.start()
        } else {
            sheet.overlay.remove(bubble)
            hint = null
        }
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        if (!pressed) hideHint()
    }

    override fun onHoverChanged(hovered: Boolean) {
        super.onHoverChanged(hovered)
        if (hovered) postDelayed(hoverHint, ViewConfiguration.getLongPressTimeout().toLong())
        else if (!isPressed) hideHint()
    }

    fun showTimes(shown: Boolean, animate: Boolean = true) {
        hideHint(animate = false)
        motion?.cancel()
        isSelected = shown
        contentDescription = host.getString(if (shown) R.string.ui_lyrics_hide_times else R.string.ui_lyrics_show_times)
        val target = if (shown) 1f else 0f
        if (!animate || !isLaidOut || (progress == target) || !ValueAnimator.areAnimatorsEnabled()) {
            drawProgress(target)
            return
        }
        drawProgress(progress)
        motion = ValueAnimator.ofFloat(progress, target).apply {
            duration = (AirUiTokens.Motion.ChildEnterMs * abs(target - progress)).toLong()
            interpolator = EntranceMotion.ease
            addUpdateListener { drawProgress(it.animatedValue as Float) }
            start()
        }
    }

    private fun drawProgress(value: Float) {
        progress = value
        onProgress(value)
        clock.color = ColorUtils.blendARGB(host.colorTextMuted, host.colorAccent, value)
        circle.setColor(ColorUtils.setAlphaComponent(clock.color, 20 + (value * 24).toInt()))
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val unit = resources.displayMetrics.density
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(unit, unit)
        canvas.drawCircle(0f, 0f, 9.5f, clock)
        canvas.drawLine(0f, 0f, 4f, 2f * progress, clock)
        canvas.save()
        canvas.rotate(18f * (1f - progress))
        canvas.drawLine(0f, 0f, 0f, -5f, clock)
        canvas.restore()
        val slash = (1f - (progress * 1.45f)).coerceAtLeast(0f)
        if (slash > 0f) {
            val end = -9f + (18f * slash)
            canvas.drawLine(-9f, -9f, end, end, clock)
        }
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        hideHint(animate = false)
        motion?.cancel()
        drawProgress(if (isSelected) 1f else 0f)
        super.onDetachedFromWindow()
    }
}

@SuppressLint("ViewConstructor")
private class TimecodeHint(host: MainActivityUiHost, label: CharSequence, availableWidth: Int) : View(host) {
    private val padX = host.dp(12)
    private val padY = host.dp(AirUiTokens.Space.Md)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.blendARGB(host.colorTextStrong, host.colorAccent, 0.18f)
    }
    private val radius = host.dp(AirUiTokens.Radius.Sm).toFloat()
    private val lines: StaticLayout

    init {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = host.colorCard
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, AirUiTokens.TextSize.Caption, resources.displayMetrics,
            )
        }
        val limit = availableWidth - (2 * (padX + host.dp(AirUiTokens.Space.PageH)))
        val width = kotlin.math.ceil(paint.measureText(label, 0, label.length)).toInt().coerceAtMost(limit)
        lines = StaticLayout.Builder.obtain(label, 0, label.length, paint, width).setIncludePad(false).build()
        layout(0, 0, width + (2 * padX), lines.height + (2 * padY))
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, fill)
        canvas.withTranslation(padX.toFloat(), padY.toFloat()) { lines.draw(this) }
    }
}

internal class TimecodeTextMotion(
    private val pane: ViewGroup,
    private val input: EditText,
    private val travel: Int,
) {
    private var outgoing: View? = null
    private var toCodes = false

    fun begin(showTimes: Boolean) {
        finish()
        val previous = input.layout ?: return
        if (!ValueAnimator.areAnimatorsEnabled() || !pane.isLaidOut) return
        toCodes = showTimes
        val left = input.totalPaddingLeft - input.scrollX
        val top = input.totalPaddingTop - input.scrollY - pane.scrollY
        // Draw only the old visible text. The live field already owns the new selection and IME.
        outgoing = object : View(input.context) {
            override fun onDraw(canvas: Canvas) {
                canvas.withTranslation(left.toFloat(), top.toFloat()) {
                    previous.draw(this)
                }
            }
        }.also {
            it.layout(0, 0, pane.width, pane.height)
            pane.overlay.add(it)
        }
    }

    fun render(progress: Float) {
        val old = outgoing ?: return
        val fraction = if (toCodes) progress else 1f - progress
        val shift = if (toCodes) travel else -travel
        old.alpha = (1f - (2f * fraction)).coerceAtLeast(0f)
        old.translationX = shift * (1f - old.alpha)
        input.alpha = ((2f * fraction) - 1f).coerceAtLeast(0f)
        input.translationX = -shift * (1f - input.alpha)
        if (fraction >= 1f) finish()
    }

    fun finish() {
        outgoing?.let { pane.overlay.remove(it) }
        outgoing = null
        input.alpha = 1f
        input.translationX = 0f
    }
}
