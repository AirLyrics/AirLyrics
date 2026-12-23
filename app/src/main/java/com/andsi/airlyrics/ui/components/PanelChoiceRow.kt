package com.andsi.airlyrics.ui.components

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatCheckedTextView
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import androidx.core.view.ViewCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorCard
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong
import kotlin.math.roundToInt

private const val CHOICE_MENU_WIDTH_DP = 184
private const val CHOICE_CHECK_WIDTH_DP = 16

internal fun MainUiHost.panelChoiceRow(
    label: CharSequence,
    options: List<CharSequence>,
    selectedIndex: Int,
    onSelectionChanged: (Int) -> Unit = {},
): View {
    require(selectedIndex in options.indices)
    var currentIndex = selectedIndex
    val labelView = TextView(this).apply {
        text = label
        textSize = AirUiTokens.TextSize.Button
        bindAppearance(this) { it.setTextColor(colorTextStrong) }
    }
    val valueView = TextView(this).apply {
        text = options[currentIndex]
        textSize = AirUiTokens.TextSize.Body
        bindAppearance(this) { it.setTextColor(colorTextMuted) }
    }
    val chevron = airIconView(R.drawable.ic_air_chevron_right, colorTextMuted).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        rotation = 90f
        layoutParams = LinearLayout.LayoutParams(dp(AirUiTokens.Layout.IconSize), dp(AirUiTokens.Layout.IconSize))
        bindAppearance(this) { it.imageTintList = ColorStateList.valueOf(colorTextMuted) }
    }
    val row = AdaptiveLabelValueLayout(
        context = this,
        labelView = labelView,
        valueView = valueView,
        trailingView = chevron,
        horizontalGapPx = dp(AirUiTokens.SettingsPanel.ControlGap),
        verticalGapPx = dp(AirUiTokens.Space.Lg),
        trailingGapPx = dp(AirUiTokens.Space.Sm),
    ).apply {
        minimumHeight = dp(AirUiTokens.Layout.IconTouchSize)
        setPadding(0, dp(AirUiTokens.Space.Xl), 0, dp(AirUiTokens.Space.Xl))
        isFocusable = true
        ViewCompat.setScreenReaderFocusable(this, true)
        enableSoftPressFeedback()
    }
    val menu = ChoiceMenu(this, selectedIndex).apply {
        ViewCompat.setAccessibilityPaneTitle(this, label)
    }
    val popup = AnchoredMenuPopup(menu) { fraction ->
        chevron.rotation = 90f - (180f * fraction)
    }
    val buttons = options.mapIndexed { index, option ->
        panelMenuOption(option, index == currentIndex).also {
            menu.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }
    buttons.forEachIndexed { index, button ->
        button.setOnClickListener {
            val changed = index != currentIndex
            if (changed) {
                buttons[currentIndex].apply {
                    isChecked = false
                    updatePanelMenuSelection(this)
                }
                button.isChecked = true
                updatePanelMenuSelection(button)
                currentIndex = index
                menu.select(index)
                valueView.text = options[index]
            }
            popup.dismiss()
            if (changed) onSelectionChanged(index)
        }
    }
    popup.setOnDismissListener {
        if (row.isAttachedToWindow && row.isShown && !row.isInTouchMode) row.requestFocus()
    }
    row.addOnAttachStateChangeListener(
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = popup.dismissImmediately()
        },
    )
    row.setOnClickListener {
        if (popup.isShowing) {
            if (!popup.reopenIfFading()) popup.dismiss()
            return@setOnClickListener
        }
        if (!row.isAttachedToWindow || !row.isShown || (row.width <= 0)) return@setOnClickListener
        popup.width = minOf(row.width, dp(CHOICE_MENU_WIDTH_DP))
        popup.showAsDropDown(row, 0, dp(AirUiTokens.Space.Sm), Gravity.END)
        if (!row.isInTouchMode) buttons[currentIndex].requestFocus()
    }
    return row
}

private fun MainUiHost.panelMenuOption(
    title: CharSequence,
    selected: Boolean,
): AppCompatCheckedTextView = AppCompatCheckedTextView(this).apply {
    text = title
    setCheckMarkDrawable(null)
    background = null
    isChecked = selected
    textSize = AirUiTokens.TextSize.Button
    gravity = Gravity.START or Gravity.CENTER_VERTICAL
    minimumHeight = dp(AirUiTokens.Layout.IconTouchSize)
    val side = dp(AirUiTokens.SettingsPanel.ControlGap)
    val vertical = dp(AirUiTokens.Space.Lg)
    setPaddingRelative(side, vertical, side, vertical)
    setAirStartIcon(
        this@panelMenuOption,
        R.drawable.ic_air_check,
        Color.TRANSPARENT,
        paddingDp = AirUiTokens.Space.Xl,
        sizeDp = CHOICE_CHECK_WIDTH_DP,
    )
    bindAppearance(this) { updatePanelMenuSelection(it) }
    isFocusable = true
    enableSoftPressFeedback()
}

private fun MainUiHost.updatePanelMenuSelection(option: AppCompatCheckedTextView) {
    if (option.isChecked) {
        option.setTextColor(airTonalButtonStyle(AirTonalButtonTone.SELECTED).textColor)
    } else {
        option.setTextColor(colorTextStrong)
    }
    option.compoundDrawablesRelative[0]?.setTint(if (option.isChecked) option.currentTextColor else Color.TRANSPARENT)
}

internal class ChoiceMenu(host: MainUiHost, private var selected: Int) : LinearLayout(host) {
    var activation = PanelActivation.TOUCH
    private val surface = GradientDrawable()
    private val highlight = GradientDrawable()
    private val travel = host.dp(6)
    private var squash = 0f
    private var fromBottom = false
    private var position = selected.toFloat()
    private var destination = selected
    private var slide: ValueAnimator? = null

    init {
        orientation = VERTICAL
        val inset = host.dp(AirUiTokens.Space.Sm)
        setPadding(inset, inset, inset, inset)
        setWillNotDraw(false)
        surface.cornerRadius = host.dp(AirUiTokens.Radius.Md).toFloat()
        highlight.cornerRadius = host.dp(AirUiTokens.Radius.Sm).toFloat()
        host.bindAppearance(this) {
            surface.setColor(host.colorCard)
            surface.setStroke(host.dp(AirUiTokens.Stroke.Hairline), host.colorStroke)
            val (fill, stroke, _, strokeWidth) = host.airTonalButtonStyle(AirTonalButtonTone.SELECTED)
            highlight.setColor(fill)
            highlight.setStroke(host.dp(strokeWidth), stroke)
            invalidate()
        }
    }

    fun reveal(amount: Float, time: Float, above: Boolean, durationMs: Int) {
        fromBottom = above
        updateSurface()
        val speed = durationMs.toFloat() / AirUiTokens.Motion.MenuEnterMs
        val remaining = 1f - amount
        squash = remaining * speed
        val offset = travel * speed * if (above) 1f else -1f
        val elapsed = time * AirUiTokens.Motion.MenuEnterMs
        alpha = (elapsed / AirUiTokens.Motion.MenuFadeMs).coerceIn(0f, 1f)
        for (index in 0 until childCount) {
            val order = if (above) childCount - index - 1 else index
            val delay = 25 + (order.coerceAtMost(7) * AirUiTokens.Motion.MenuStaggerMs)
            val progress = ((elapsed - delay) / 130f).coerceIn(0f, 1f)
            getChildAt(index).apply {
                alpha = progress
                translationY = offset * (1f - progress)
            }
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateSurface()
    }

    private fun updateSurface() {
        pivotX = if (layoutDirection == LAYOUT_DIRECTION_RTL) 0f else width.toFloat()
        pivotY = if (fromBottom) height.toFloat() else 0f
        surface.setBounds(0, 0, width, height)
    }

    override fun draw(canvas: Canvas) {
        val shift = travel * squash * (if (fromBottom) 1f else -1f)
        canvas.withTranslation(0f, shift) {
            withScale(1f - (0.04f * squash), 1f - (0.14f * squash), pivotX, pivotY) {
                super.draw(canvas)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        surface.draw(canvas)
        val index = position.toInt()
        val first = getChildAt(index)
        val next = getChildAt((index + 1).coerceAtMost(childCount - 1))
        val fraction = position - index
        val top = first.top + ((next.top - first.top) * fraction).roundToInt()
        val bottom = first.bottom + ((next.bottom - first.bottom) * fraction).roundToInt()
        highlight.setBounds(0, 0, first.width, bottom - top)
        highlight.alpha = (first.alpha * 255).roundToInt()
        canvas.withTranslation(first.left.toFloat(), top.toFloat()) {
            highlight.draw(this)
        }
    }

    fun setOptionsActive(active: Boolean) {
        importantForAccessibility = if (active) IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        for (index in 0 until childCount) getChildAt(index).isClickable = active
    }

    fun select(index: Int) {
        selected = index
        moveTo(index)
    }

    private fun moveTo(index: Int) {
        if (destination == index) return
        destination = index
        slide?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            position = index.toFloat()
            invalidate()
            return
        }
        slide = ValueAnimator.ofFloat(position, index.toFloat()).apply {
            duration = AirUiTokens.Motion.TextCursorSlideMs
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                position = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun track(event: MotionEvent) {
        val index = (0 until childCount).firstOrNull {
            val child = getChildAt(it)
            (event.x >= child.left) && (event.x < child.right) && (event.y >= child.top) && (event.y < child.bottom)
        }
        moveTo(index ?: selected)
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) moveTo(selected) else track(event)
        return super.dispatchHoverEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        activation = event.panelActivation()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> track(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> moveTo(selected)
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        activation = PanelActivation.KEYBOARD
        return super.dispatchKeyEvent(event)
    }

    override fun onDetachedFromWindow() {
        slide?.cancel()
        destination = selected
        position = selected.toFloat()
        super.onDetachedFromWindow()
    }
}
