package com.andsi.airlyrics.ui.components

import android.animation.ValueAnimator
import android.app.Dialog
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.state.bindInteractionScroll
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorSurfaceLight
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.widgets.interpolateTabBounds
import com.andsi.airlyrics.ui.widgets.mainTabInterpolator
import kotlin.math.roundToInt

private const val MAX_PAGE_HEIGHT_DP = 360

private enum class LyricsFormatGuidePage {
    LRC,
    TTML
}

internal fun MainUiHost.showLyricsFormatGuideDialog(
    lrcGuide: String,
    ttmlGuide: String,
): Dialog {
    val restoredPage = interactions.read("formatGuide")?.getString("page")
    if (interactions.read("formatGuide") == null) interactions.write("formatGuide") { putString("page", "LRC") }
    val pageText = TextView(this).apply {
        text = if (restoredPage == "TTML") ttmlGuide else lrcGuide
        textSize = AirUiTokens.TextSize.Body
        setTextColor(colorTextMuted)
        setLineSpacing(dp(AirUiTokens.Space.Xs).toFloat(), 1f)
    }
    val pageScroll = object : ScrollView(this) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(
                widthMeasureSpec,
                MeasureSpec.makeMeasureSpec(
                    if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) dp(MAX_PAGE_HEIGHT_DP)
                    else MeasureSpec.getSize(heightMeasureSpec).coerceAtMost(dp(MAX_PAGE_HEIGHT_DP)),
                    MeasureSpec.AT_MOST,
                ),
            )
        }
    }.apply {
        applyAirScrollbar(this@showLyricsFormatGuideDialog)
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        setPadding(
            dp(AirUiTokens.Space.ButtonH),
            dp(AirUiTokens.Space.CardV),
            dp(AirUiTokens.Space.ButtonH),
            dp(AirUiTokens.Space.CardV),
        )
        background = GradientDrawable().apply {
            cornerRadius = dp(AirUiTokens.Radius.Sm).toFloat()
            setColor(colorSurfaceLight)
            setStroke(dp(AirUiTokens.Stroke.Hairline), colorStroke)
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(MAX_PAGE_HEIGHT_DP), 1f,
        ).apply {
            setMargins(0, dp(AirUiTokens.Space.Xl), 0, 0)
        }
        addView(
            pageText,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
    }

    bindInteractionScroll(pageScroll, "formatGuide.scroll")
    val host = this
    var selectedPage = if (restoredPage == "TTML") LyricsFormatGuidePage.TTML else LyricsFormatGuidePage.LRC

    fun formatTab(label: String, page: LyricsFormatGuidePage): TextView {
        return TextView(this).apply {
            text = label
            textSize = AirUiTokens.TextSize.Body
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(AirUiTokens.Layout.IconTouchSize)
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f,
            )
            enableSoftPressFeedback(AirUiTokens.Motion.StrongPressScale)
            isSelected = page == selectedPage
        }
    }

    val lrcTab = formatTab(getString(R.string.ui_lyrics_format_lrc_tab), LyricsFormatGuidePage.LRC)
    val ttmlTab = formatTab(getString(R.string.ui_lyrics_format_ttml_tab), LyricsFormatGuidePage.TTML)

    val tabs = object : LinearLayout(host) {
        private val capsule = RectF()
        private val idle = GradientDrawable()
        private val active = GradientDrawable()
        private var idleText = 0
        private var activeText = 0
        private var durationMs = AirUiTokens.Motion.MainTabTouchMs
        private var animator: ValueAnimator? = null
        private var fadeFrame: Runnable? = null
        private val selectedTab get() = if (lrcTab.isSelected) lrcTab else ttmlTab
        private val selectedText get() = if (lrcTab.isSelected) lrcGuide else ttmlGuide

        init {
            orientation = HORIZONTAL
            setPadding(
                dp(AirUiTokens.Space.Xs),
                dp(AirUiTokens.Space.Xs),
                dp(AirUiTokens.Space.Xs),
                dp(AirUiTokens.Space.Xs),
            )
            background = GradientDrawable().apply {
                cornerRadius = dp(AirUiTokens.Radius.Md).toFloat()
                setColor(colorSurfaceLight)
                setStroke(dp(AirUiTokens.Stroke.Hairline), colorStroke)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            addView(lrcTab)
            addView(ttmlTab)
            lrcTab.setOnClickListener { select(LyricsFormatGuidePage.LRC) }
            ttmlTab.setOnClickListener { select(LyricsFormatGuidePage.TTML) }
            host.bindAppearance(this) {
                idleText = style(idle, AirTonalButtonTone.DEFAULT)
                activeText = style(active, AirTonalButtonTone.SELECTED)
                updateLabels()
            }
        }

        private fun style(shape: GradientDrawable, tone: AirTonalButtonTone): Int {
            val (fillColor, strokeColor, textColor, strokeWidthDp) = host.airTonalButtonStyle(tone)
            shape.cornerRadius = dp(AirUiTokens.Radius.Sm).toFloat()
            shape.setColor(fillColor)
            shape.setStroke(dp(strokeWidthDp), strokeColor)
            return textColor
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                durationMs = if (event.isFromSource(InputDevice.SOURCE_MOUSE) ||
                    event.isFromSource(InputDevice.SOURCE_TOUCHPAD)) AirUiTokens.Motion.MainTabPointerMs
                else AirUiTokens.Motion.MainTabTouchMs
            }
            return super.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            durationMs = AirUiTokens.Motion.MainTabKeyboardMs
            return super.dispatchKeyEvent(event)
        }

        private fun bounds(tab: View) = RectF(
            tab.left.toFloat(), tab.top.toFloat(), tab.right.toFloat(), tab.bottom.toFloat(),
        )

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            if (changed || capsule.isEmpty) {
                stop()
                finish()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            for (index in 0 until childCount) {
                val tab = getChildAt(index)
                val distance = kotlin.math.abs(capsule.centerX() - (tab.left + (tab.width / 2f)))
                idle.alpha = (255 * (distance / tab.width.coerceAtLeast(1)).coerceAtMost(1f)).roundToInt()
                idle.setBounds(tab.left, tab.top, tab.right, tab.bottom)
                idle.draw(canvas)
            }
            active.setBounds(
                capsule.left.roundToInt(), capsule.top.roundToInt(),
                capsule.right.roundToInt(), capsule.bottom.roundToInt(),
            )
            active.draw(canvas)
        }

        private fun updateLabels() {
            fun tint(tab: TextView) {
                val center = tab.left + (tab.width / 2f)
                val covered = if (capsule.isEmpty) tab.isSelected else center in capsule.left..capsule.right
                val amount = if (covered) active.alpha / 255f else 0f
                val color = ColorUtils.blendARGB(idleText, activeText, amount)
                if (tab.currentTextColor != color) tab.setTextColor(color)
            }
            tint(lrcTab)
            tint(ttmlTab)
            invalidate()
        }

        private fun stop() {
            animator?.cancel()
            animator = null
            fadeFrame?.let { removeCallbacks(it) }
            fadeFrame = null
        }

        private fun showSelectedText() {
            if (pageText.text == selectedText) return
            pageText.text = selectedText
            pageScroll.scrollTo(0, 0)
        }

        private fun finish() {
            capsule.set(bounds(selectedTab))
            active.alpha = 255
            updateLabels()
            showSelectedText()
            pageText.alpha = 1f
            pageText.translationX = 0f
        }

        override fun onDetachedFromWindow() {
            stop()
            super.onDetachedFromWindow()
        }

        private fun select(page: LyricsFormatGuidePage) {
            if (page == selectedPage) return
            stop()
            selectedPage = page
            interactions.write("formatGuide") { putString("page", page.name) }
            lrcTab.isSelected = page == LyricsFormatGuidePage.LRC
            ttmlTab.isSelected = page == LyricsFormatGuidePage.TTML
            if (!isLaidOut || !isAttachedToWindow) {
                finish()
                return
            }
            val from = RectF(capsule)
            val to = bounds(selectedTab)
            val spatial = ValueAnimator.areAnimatorsEnabled()
            val distance = if (spatial) dp(AirUiTokens.Layout.LyricsSlideDistanceDp).toFloat() else 0f
            val travel = if (to.centerX() > from.centerX()) distance else -distance
            val sameText = pageText.text == selectedText
            val startOpacity = active.alpha
            val startAlpha = pageText.alpha
            val startX = pageText.translationX
            fun drawFrame(fraction: Float) {
                if (fraction >= 1f) {
                    animator = null
                    finish()
                    return
                }
                if (spatial) {
                    interpolateTabBounds(capsule, from, to, fraction)
                    active.alpha = (startOpacity + (255 - startOpacity) * fraction).roundToInt()
                } else {
                    if (fraction >= 0.5f) capsule.set(to)
                    active.alpha = when {
                        from == to -> startOpacity + (255 - startOpacity) * fraction
                        fraction < 0.5f -> startOpacity * (1f - 2f * fraction)
                        else -> 255 * (2f * fraction - 1f)
                    }.roundToInt()
                }
                updateLabels()
                val exitEnd = if (spatial) AirUiTokens.Motion.MainTabExitEnd else 0.5f
                when {
                    sameText -> {
                        val progress = mainTabInterpolator.getInterpolation(fraction)
                        pageText.alpha = startAlpha + ((1f - startAlpha) * progress)
                        pageText.translationX = startX * (1f - progress)
                    }
                    fraction < exitEnd -> {
                        val progress = fraction / exitEnd
                        pageText.alpha = startAlpha * (1f - progress)
                        pageText.translationX = startX - ((travel + startX) * progress)
                    }
                    else -> {
                        showSelectedText()
                        val enter = ((fraction - AirUiTokens.Motion.MainTabEnterStart) * 2f).coerceAtLeast(0f)
                        pageText.alpha = enter
                        pageText.translationX = travel * (1f - enter)
                    }
                }
            }
            if (spatial) {
                val running = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = durationMs
                    interpolator = LinearInterpolator()
                    addUpdateListener { drawFrame(it.animatedFraction) }
                }
                animator = running
                running.start()
            } else {
                val began = SystemClock.uptimeMillis()
                val frame = object : Runnable {
                    override fun run() {
                        if (fadeFrame !== this) return
                        val elapsed = SystemClock.uptimeMillis() - began
                        val progress = (elapsed.toFloat() / AirUiTokens.Motion.MainTabReducedMotionMs).coerceAtMost(1f)
                        drawFrame(progress)
                        if (progress < 1f) postOnAnimation(this) else fadeFrame = null
                    }
                }
                fadeFrame = frame
                postOnAnimation(frame)
            }
        }
    }

    return showAirDialog(
        title = null,
        positiveText = getString(R.string.ui_ok),
        useOuterScroll = false,
        onUserDismiss = { interactions.removePrefix("formatGuide") },
        body = {
            addView(tabs)
            addView(pageScroll)
        },
    )
}
