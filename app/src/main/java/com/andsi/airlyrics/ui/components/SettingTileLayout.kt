package com.andsi.airlyrics.ui.components

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withTranslation
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.design.tokens.EntranceMotion
import com.andsi.airlyrics.ui.model.FloatingSettingTile
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorAccentText
import com.andsi.airlyrics.ui.theme.colorCard
import com.andsi.airlyrics.ui.theme.colorIconOnAccent
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong

@SuppressLint("ViewConstructor")
internal class SettingTileLayout(host: MainUiHost, item: FloatingSettingTile) : FrameLayout(host) {
    val titleView = InlineOverflowTextView(host).apply {
        text = item.title
        textSize = AirUiTokens.TextSize.Button + 1f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(host.colorTextStrong)
    }
    private val summaryView = InlineOverflowTextView(host).apply {
        text = item.subtitle
        textSize = AirUiTokens.TextSize.BodySmall
        setTextColor(host.colorTextMuted)
        setPadding(0, host.dp(AirUiTokens.Space.Lg), 0, 0)
        item.onSubtitleViewCreated?.invoke(this)
    }
    private val gap = host.dp(AirUiTokens.Layout.SettingGap)
    private val originalContent = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        val icon = FrameLayout(host).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(host.colorAccent)
            }
            val size = host.dp(AirUiTokens.Layout.IconSize)
            addView(host.airIconView(item.iconRes, host.colorIconOnAccent), LayoutParams(size, size, Gravity.CENTER))
        }
        val iconSize = host.dp(AirUiTokens.Layout.FloatingTileIconSize)
        addView(icon, LinearLayout.LayoutParams(iconSize, iconSize).apply { bottomMargin = gap })
        addView(
            LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                addView(titleView)
                addView(summaryView)
            },
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
        )
    }
    private val hintLabel = TextView(host).apply {
        textSize = AirUiTokens.TextSize.BodySmall
        val (summaryLightness) = DoubleArray(3).also { ColorUtils.colorToLAB(host.colorTextMuted, it) }
        val (_, accentA, accentB) = DoubleArray(3).also { ColorUtils.colorToLAB(host.colorAccentText, it) }
        val chromaFraction = 0.2
        setTextColor(ColorUtils.LABToColor(summaryLightness, accentA * chromaFraction, accentB * chromaFraction))
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
    }
    private val accessibility = host.getSystemService(AccessibilityManager::class.java)
    private val hintScrollSpeed = host.dp(AirUiTokens.Motion.FloatingTipScrollDpPerSecond).coerceAtLeast(1)
    private var hintScrollAllowed = false
    private var hintScroll: ValueAnimator? = null
    private val hintLayer = object : ScrollView(host) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                stopHintScroll()
                parent.requestDisallowInterceptTouchEvent(true)
            }
            return super.dispatchTouchEvent(event)
        }

        override fun onGenericMotionEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_SCROLL) stopHintScroll()
            return super.onGenericMotionEvent(event)
        }

        override fun onDetachedFromWindow() {
            stopHintScroll()
            super.onDetachedFromWindow()
        }
    }.apply {
        visibility = INVISIBLE
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(hintLabel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val widthChanged = (right - left) != (oldRight - oldLeft)
            val heightChanged = (bottom - top) != (oldBottom - oldTop)
            if (widthChanged || heightChanged) {
                stopHintScroll()
                startHintScroll()
            }
        }
    }
    val scrollableHint: View?
        get() = hintLayer.takeIf {
            it.isShown && (it.canScrollVertically(1) || it.canScrollVertically(-1))
        }
    private val textScroll = InlineTextScrollController(this, listOf(titleView, summaryView))
    var panelActivation = PanelActivation.TOUCH
        private set

    var tileDrag: TileDrag? = null
    private var touching = false

    interface TileDrag {
        fun hold(tile: SettingTileLayout): Boolean
        fun touch(tile: SettingTileLayout, event: MotionEvent)
    }

    override fun performLongClick(): Boolean {
        if (touching && (tileDrag?.hold(this) == true)) {
            textScroll.stop()
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            return true
        }
        return super.performLongClick()
    }

    fun readAfterHold() {
        super.performLongClick()
    }

    init {
        item.onViewCreated?.invoke(this)
        background = GradientDrawable().apply {
            cornerRadius = host.dp(AirUiTokens.Radius.Card).toFloat()
            setColor(host.colorCard)
            setStroke(host.dp(AirUiTokens.Stroke.Hairline), host.colorStroke)
        }
        addView(originalContent, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(hintLayer, LayoutParams(LayoutParams.MATCH_PARENT, 0))
        alpha = if (item.enabled) 1f else 0.48f
        if (item.enabled) {
            enableSoftPressFeedback(AirUiTokens.Motion.FloatingTilePressScale)
            setOnClickListener {
                textScroll.stop()
                item.onClick(this)
            }
        }
        textScroll.bind(host) {
            host.showFullText(titleView.text.toString(), summaryView.text.toString())
        }
        minimumHeight = host.dp(AirUiTokens.Layout.FloatingTileMinHeight)
        val inset = host.dp(AirUiTokens.Space.ButtonH)
        setPadding(inset, gap, inset, gap)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val width = (measuredWidth - paddingLeft - paddingRight).coerceAtLeast(0)
        val height = (measuredHeight - paddingTop - paddingBottom).coerceAtLeast(0)
        // Size the viewport from the measured tile so long hints cannot resize the grid.
        hintLayer.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
    }

    fun setPanelHint(next: String, animateReplacement: Boolean) {
        val label = hintLabel
        stopHintScroll()
        label.animate().cancel()
        if (animateReplacement && hintLayer.isVisible && label.text.isNotEmpty() && ValueAnimator.areAnimatorsEnabled()) {
            label.animate().alpha(0f).setDuration(120L).withEndAction {
                replaceHintText(next)
                label.translationY = 4f * resources.displayMetrics.density
                label.animate().translationY(0f).alpha(1f).setDuration(160L)
                    .setInterpolator(EntranceMotion.ease).withEndAction(::startHintScroll).start()
            }.start()
        } else {
            label.alpha = 1f
            label.translationY = 0f
            replaceHintText(next)
            startHintScroll()
        }
    }

    fun showPanelHint(originalOpacity: Float, hintOpacity: Float, scrollAllowed: Boolean) {
        originalContent.alpha = originalOpacity
        hintLayer.alpha = hintOpacity
        hintLayer.visibility = if (hintOpacity > 0f) VISIBLE else INVISIBLE
        if ((originalOpacity == 1f) && (hintOpacity == 0f)) hintLabel.animate().cancel()
        if (hintScrollAllowed == scrollAllowed) return
        hintScrollAllowed = scrollAllowed
        if (scrollAllowed) startHintScroll() else stopHintScroll()
    }

    private fun replaceHintText(text: String) {
        hintLabel.text = text
        hintLayer.scrollTo(0, 0)
    }

    private fun startHintScroll() {
        if (!canAutoScrollHint()) return
        hintLayer.doOnLayout {
            if (!canAutoScrollHint() || (hintScroll != null)) return@doOnLayout
            val start = hintLayer.scrollY
            val end = hintLabel.height - hintLayer.height
            if (end <= start) return@doOnLayout
            val reading = ValueAnimator.ofInt(start, end).apply {
                startDelay = AirUiTokens.Motion.FloatingTipScrollDelayMs
                duration = ((end - start) * 1000L / hintScrollSpeed).coerceAtLeast(1L)
                interpolator = LinearInterpolator()
                addUpdateListener {
                    if (canAutoScrollHint()) hintLayer.scrollTo(0, it.animatedValue as Int)
                    else stopHintScroll()
                }
                doOnEnd { if (hintScroll === it) hintScroll = null }
            }
            hintScroll = reading
            reading.start()
        }
    }

    private fun canAutoScrollHint() =
        hintScrollAllowed && hintLayer.isShown && hintLabel.alpha == 1f &&
            ValueAnimator.areAnimatorsEnabled() && accessibility?.isTouchExplorationEnabled != true

    private fun stopHintScroll() {
        val reading = hintScroll
        hintScroll = null
        reading?.cancel()
    }

    fun drawOriginalContents(canvas: Canvas) {
        canvas.withTranslation(originalContent.left.toFloat(), originalContent.top.toFloat()) {
            originalContent.draw(this)
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touching = true
            panelActivation = event.panelActivation()
        }
        tileDrag?.touch(this, event)
        if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.actionMasked == MotionEvent.ACTION_UP) {
            touching = false
        }
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) panelActivation = PanelActivation.TOUCH
        return super.dispatchTouchEvent(event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        panelActivation = PanelActivation.KEYBOARD
        return try {
            super.onKeyUp(keyCode, event)
        } finally {
            panelActivation = PanelActivation.TOUCH
        }
    }

    override fun performClick(): Boolean = try {
        super.performClick()
    } finally {
        panelActivation = PanelActivation.TOUCH
    }
}
