package com.andsi.airlyrics.ui.navigation

import com.andsi.airlyrics.R

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.components.enableSoftPressFeedback
import com.andsi.airlyrics.ui.components.setAirTopIcon
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorOnAccent
import com.andsi.airlyrics.ui.theme.colorIconOnAccent
import com.andsi.airlyrics.ui.theme.colorSurface
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.widgets.WaterTabHighlightView
import com.andsi.airlyrics.ui.widgets.mainTabInterpolator
import com.andsi.airlyrics.design.tokens.AirUiTokens

private class TabBar(private val host: MainUiHost) : FrameLayout(host) {
    var selectionMotion: TabSelectionMotion? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var grab: RectF? = null
    private var downX = 0f
    private var downY = 0f
    var dragging = false
        private set

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                grab = host.tabHighlight?.takeIf { host.tabRow?.orientation == LinearLayout.HORIZONTAL }
                    ?.let { it.grabBounds(downX - it.left, downY - it.top) }
            }
            MotionEvent.ACTION_MOVE -> {
                val origin = grab ?: return false
                val dx = kotlin.math.abs(event.x - downX)
                val dy = kotlin.math.abs(event.y - downY)
                if (maxOf(dx, dy) <= touchSlop) return false
                if (dy >= dx) {
                    grab = null
                    return false
                }
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                selectionMotion?.finish()
                track(origin, event.x)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> grab = null
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val origin = grab?.takeIf { dragging } ?: return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> track(origin, event.x)
            MotionEvent.ACTION_UP -> {
                val target = track(origin, event.x)
                release(target, event.fromPointer())
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> release(null)
        }
        return true
    }

    private fun track(origin: RectF, x: Float): Page? {
        val row = host.tabRow ?: return null
        val highlight = host.tabHighlight ?: return null
        val dx = x - downX
        val motion = ValueAnimator.areAnimatorsEnabled()
        val center = if (motion) highlight.dragTo(origin, dx) else origin.centerX() + dx
        val rowX = center + highlight.left - row.left
        var nearest: Page? = null
        var distance = Float.MAX_VALUE
        host.tabViews.forEach { (page, label) ->
            val slot = label.parent as View
            val gap = kotlin.math.abs(slot.left + (slot.width / 2f) - rowX)
            if (gap < distance) {
                nearest = page
                distance = gap
            }
        }
        if (motion) tintTabs(nearest.takeIf { distance <= origin.width() / 2f })
        return nearest
    }

    private fun tintTabs(page: Page?) {
        host.tabViews.forEach { (key, label) ->
            val selected = key == page
            val color = if (selected) host.colorOnAccent else host.colorTextMuted
            if (label.currentTextColor != color) {
                label.setTextColor(color)
                label.compoundDrawablesRelative.forEach {
                    it?.setTint(if (selected) host.colorIconOnAccent else color)
                }
            }
        }
    }

    private fun release(target: Page?, pointer: Boolean = false) {
        grab = null
        if (!dragging) return
        dragging = false
        parent?.requestDisallowInterceptTouchEvent(false)
        if (target != null && target != host.currentPage) {
            val slot = host.tabViews.getValue(target).parent as TabSlot
            slot.activateFromDrag(pointer)
        } else {
            tintTabs(host.currentPage)
            host.positionTabHighlight(animate = true)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        release(null)
    }

    override fun onDetachedFromWindow() {
        grab = null
        dragging = false
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Measure the labels first so the match-parent highlight cannot expand the bar.
        val content = getChildAt(childCount - 1)
        content.measure(
            getChildMeasureSpec(widthMeasureSpec, paddingLeft + paddingRight, LayoutParams.MATCH_PARENT),
            MeasureSpec.UNSPECIFIED,
        )
        val desiredHeight = maxOf(minimumHeight, content.measuredHeight + paddingTop + paddingBottom)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(resolveSize(desiredHeight, heightMeasureSpec), MeasureSpec.EXACTLY))
    }
}

private class TabSlot(context: Context) : FrameLayout(context) {
    private var clickDuration = AirUiTokens.Motion.MainTabTouchMs
    var selectionDuration: Long? = null
    var retiringLabel: BitmapDrawable? = null
        private set

    override fun setOnTouchListener(listener: OnTouchListener?) {
        val touchFeedback = listener?.let { feedback ->
            OnTouchListener { view, event -> !event.fromPointer() && feedback.onTouch(view, event) }
        }
        super.setOnTouchListener(touchFeedback)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> clickDuration = if (event.fromPointer()) {
                AirUiTokens.Motion.MainTabPointerMs
            } else AirUiTokens.Motion.MainTabTouchMs
            MotionEvent.ACTION_CANCEL -> clickDuration = AirUiTokens.Motion.MainTabTouchMs
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        clickDuration = AirUiTokens.Motion.MainTabKeyboardMs
        return try {
            super.onKeyUp(keyCode, event)
        } finally {
            clickDuration = AirUiTokens.Motion.MainTabTouchMs
        }
    }

    override fun performClick(): Boolean = try {
        super.performClick()
    } finally {
        clickDuration = AirUiTokens.Motion.MainTabTouchMs
    }

    fun activateFromDrag(pointer: Boolean) {
        clickDuration = if (pointer) AirUiTokens.Motion.MainTabPointerMs else AirUiTokens.Motion.MainTabTouchMs
        performClick()
    }

    fun recordSelection() {
        selectionDuration = clickDuration
    }

    fun replaceRetiringLabel(label: BitmapDrawable?) {
        retiringLabel?.let(overlay::remove)
        retiringLabel = label
        label?.let(overlay::add)
    }
}

private fun MotionEvent.fromPointer(): Boolean =
    isFromSource(InputDevice.SOURCE_MOUSE) || isFromSource(InputDevice.SOURCE_TOUCHPAD)

private val MainUiHost.tabBar: TabBar? get() = tabRow?.parent as? TabBar

internal fun MainUiHost.takeTabSelectionDuration(): Long {
    val duration = (tabViews[currentPage]?.parent as? TabSlot)?.selectionDuration
    tabViews.values.forEach { (it.parent as? TabSlot)?.selectionDuration = null }
    return duration ?: AirUiTokens.Motion.MainTabTouchMs
}

internal fun createBottomTabs(activity: MainUiHost): View = with(activity) {
    val shell = TabBar(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        minimumHeight = dp(AirUiTokens.Layout.BottomBarHeight)
        setPadding(dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs), dp(AirUiTokens.Space.Xl), dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs), dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs))
        clipToPadding = false
        clipChildren = false
        background = GradientDrawable().apply {
            setColor(colorSurface)
            cornerRadii = floatArrayOf(
                dp(AirUiTokens.Radius.Card).toFloat(), dp(AirUiTokens.Radius.Card).toFloat(),
                dp(AirUiTokens.Radius.Card).toFloat(), dp(AirUiTokens.Radius.Card).toFloat(),
                0f, 0f,
                0f, 0f,
            )
        }
    }

    bindAppearance(shell) { (it.background as GradientDrawable).setColor(colorSurface) }

    tabHighlight = WaterTabHighlightView(this, colorAccent).apply {
        bindAppearance(this) { it.setAccentColor(colorAccent) }
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
    }

    val bar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        clipToPadding = false
        clipChildren = false
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER,
        )
    }
    tabRow = bar

    addTab(activity, bar, Page.MEDIA, R.string.ui_media)
    addTab(activity, bar, Page.FLOATING, R.string.ui_floating)
    addTab(activity, bar, Page.SETTINGS, R.string.ui_settings)

    shell.addView(tabHighlight)
    shell.addView(bar)
    shell.addOnLayoutChangeListener { view, _, _, _, _, oldL, oldT, oldR, oldB ->
        val widthChanged = view.width != (oldR - oldL)
        val heightChanged = view.height != (oldB - oldT)
        if (shell.selectionMotion != null) return@addOnLayoutChangeListener
        if (widthChanged || heightChanged) activity.positionTabHighlight(animate = false)
    }
    return shell
}

internal fun addTab(
    activity: MainUiHost,
    parent: LinearLayout,
    page: Page,
    @StringRes titleRes: Int,
) = with(activity) addTab@ {
    val slot = TabSlot(this).apply {
        layoutParams = if (parent.orientation == LinearLayout.VERTICAL) {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        } else LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, AirUiTokens.Motion.RestScale)
        minimumHeight = dp(48)
        clipToPadding = false
        clipChildren = false
        isClickable = true
        isFocusable = true
        enableSoftPressFeedback(AirUiTokens.Motion.DefaultPressScale)
        setOnClickListener {
            if (page == Page.FLOATING && currentPage == Page.FLOATING) {
                uiActions.toggleFloatingFromNav()
            } else if (page != currentPage) {
                recordSelection()
                uiActions.selectPage(page)
            }
        }
    }

    val tab = TextView(this).apply {
        setText(titleRes)
        gravity = Gravity.CENTER
        textSize = AirUiTokens.TextSize.Button
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        setPadding(dp(AirUiTokens.Space.Lg), dp(AirUiTokens.Space.Xl), dp(AirUiTokens.Space.Lg), dp(AirUiTokens.Space.Xl))
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER,
        )
    }

    bindAppearance(tab) { label ->
        val selected = page == currentPage
        label.setTextColor(if (selected) colorOnAccent else colorTextMuted)
        label.compoundDrawablesRelative.filterNotNull().forEach {
            androidx.core.graphics.drawable.DrawableCompat.setTint(it, if (selected) colorIconOnAccent else colorTextMuted)
        }
    }
    tabViews[page] = tab
    slot.addView(tab)
    slot.addOnAttachStateChangeListener(
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                removeQuickStatusLayer(slot)
                slot.replaceRetiringLabel(null)
                tab.alpha = if (page == currentPage) AirUiTokens.Motion.RestScale else AirUiTokens.Layout.TabUnselectedAlpha
            }
        },
    )
    parent.addView(slot)
}

@StringRes
private fun quickFloatingTabLabelRes(
    visible: Boolean,
    overlayPermissionGranted: Boolean,
): Int {
    return when {
        !overlayPermissionGranted -> R.string.ui_permit
        visible -> R.string.ui_hide
        else -> R.string.ui_show
    }
}

private fun quickFloatingTabIconRes(visible: Boolean, overlayPermissionGranted: Boolean): Int {
    return when {
        !overlayPermissionGranted -> R.drawable.ic_air_error
        visible -> R.drawable.ic_air_visibility_off
        else -> R.drawable.ic_air_visibility
    }
}

internal fun measureTabTextWidth(tab: TextView): Float {
    val layout = tab.layout ?: return tab.paint.measureText(tab.text.toString())
    return (0 until layout.lineCount).maxOfOrNull(layout::getLineWidth) ?: 0f
}

private data class TabContent(
    val text: String,
    val icon: Int?,
    val textSize: Float,
    val textColor: Int,
    val iconColor: Int,
    val alpha: Float,
)

private fun MainUiHost.tabContent(page: Page): TabContent {
    val selected = page == currentPage
    val quick = page == Page.FLOATING && selected
    val textRes = if (quick) {
        quickFloatingTabLabelRes(quickFloatingDesiredVisible, overlayPermissionGranted)
    } else when (page) {
        Page.MEDIA -> R.string.ui_media
        Page.FLOATING -> R.string.ui_floating
        Page.SETTINGS -> R.string.ui_settings
    }
    return TabContent(
        text = getString(textRes),
        icon = if (quick) quickFloatingTabIconRes(quickFloatingDesiredVisible, overlayPermissionGranted) else null,
        textSize = if (quick) AirUiTokens.Layout.BottomTabLabelTextSp.toFloat() else AirUiTokens.TextSize.Button,
        textColor = if (selected) colorOnAccent else colorTextMuted,
        iconColor = if (selected) colorIconOnAccent else colorTextMuted,
        alpha = if (selected) AirUiTokens.Motion.RestAlpha else AirUiTokens.Layout.TabUnselectedAlpha,
    )
}

private fun TextView.showTabContent(activity: MainUiHost, target: TabContent) {
    if (text.toString() != target.text) text = target.text
    tag = target.icon
    setAirTopIcon(activity, target.icon, target.iconColor)
    textSize = target.textSize
    setLineSpacing(0f, AirUiTokens.Layout.TabTextSwapScale)
    setTextColor(target.textColor)
}

internal fun updateTabs(
    activity: MainUiHost,
    animate: Boolean = true,
    animateQuickStatus: Boolean = false,
): Unit = with(activity) {
    val inFlight = tabBar?.selectionMotion
    val animatorsEnabled = ValueAnimator.areAnimatorsEnabled()
    if (inFlight?.page == currentPage && inFlight.vertical == (tabRow?.orientation == LinearLayout.VERTICAL) &&
        animatorsEnabled
    ) {
        inFlight.refresh()
        return
    }
    inFlight?.finish()
    val motion = animate && animatorsEnabled
    tabViews.forEach { (page, view) ->
        val target = tabContent(page)
        val quickControlSelected = page == Page.FLOATING && currentPage == page
        val slot = view.parent as? FrameLayout
        val activeLayer = slot?.let(::findQuickStatusLayer)
        val oldSource = activeLayer?.incoming ?: view
        val oldIconRes = activeLayer?.incomingIconRes ?: view.tag as? Int
        val textChanged = oldSource.text.toString() != target.text || oldIconRes != target.icon
        val quickSwap = animateQuickStatus && quickControlSelected && textChanged && animatorsEnabled &&
            view.isAttachedToWindow && view.width > 0 && slot != null
        val keepQuickLayer = activeLayer != null && quickControlSelected && !textChanged && animatorsEnabled
        val outgoing = if (quickSwap) copyQuickStatusLabel(activity, oldSource, oldIconRes) else null
        if (slot != null && !keepQuickLayer) removeQuickStatusLayer(slot)
        if (motion && textChanged && !quickSwap) {
            view.animate().cancel()
            view.alpha = AirUiTokens.Layout.TabTextSwapAlpha
            view.scaleX = AirUiTokens.Layout.TabTextSwapScale
            view.scaleY = AirUiTokens.Layout.TabTextSwapScale
        }
        view.showTabContent(activity, target)
        val targetScale = AirUiTokens.Motion.RestScale
        val targetAlpha = target.alpha
        if (keepQuickLayer) {
            view.animate().cancel()
            view.scaleX = targetScale
            view.scaleY = targetScale
            view.alpha = 0f
        } else if (quickSwap && outgoing != null) {
            view.animate().cancel()
            view.scaleX = targetScale
            view.scaleY = targetScale
            view.alpha = 0f
            playQuickStatusSwap(activity, slot, view, outgoing, target.icon, targetAlpha)
        } else if (motion) {
            view.animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .alpha(targetAlpha)
                .setDuration(AirUiTokens.Layout.TabAnimationMs)
                .setInterpolator(OvershootInterpolator(AirUiTokens.Layout.TabOvershoot))
                .start()
        } else {
            view.animate().cancel()
            view.scaleX = targetScale
            view.scaleY = targetScale
            view.alpha = targetAlpha
        }
    }

    val quickStatusStillAnimating = tabViews[Page.FLOATING]?.parent
        ?.let { it as? FrameLayout }
        ?.let(::findQuickStatusLayer) != null
    updateTabHighlight(
        activity, animate = motion || quickStatusStillAnimating || tabHighlight?.isAnimating == true ||
        (animateQuickStatus && ValueAnimator.areAnimatorsEnabled()),
    )
}

@SuppressLint("ViewConstructor")
private class QuickStatusLayer(context: Context, val incoming: TextView, val incomingIconRes: Int?) : FrameLayout(context)

private fun findQuickStatusLayer(slot: FrameLayout): QuickStatusLayer? =
    (0 until slot.childCount).firstNotNullOfOrNull { slot.getChildAt(it) as? QuickStatusLayer }

private fun removeQuickStatusLayer(slot: FrameLayout) {
    findQuickStatusLayer(slot)?.let { layer ->
        for (index in 0 until layer.childCount) layer.getChildAt(index).animate().cancel()
        slot.removeView(layer)
        slot.contentDescription = null
    }
}

private fun copyQuickStatusLabel(activity: MainUiHost, source: TextView, iconRes: Int?): TextView =
    TextView(activity).apply {
        text = source.text
        gravity = source.gravity
        setTextSize(TypedValue.COMPLEX_UNIT_PX, source.textSize)
        typeface = source.typeface
        includeFontPadding = source.includeFontPadding
        setLineSpacing(source.lineSpacingExtra, source.lineSpacingMultiplier)
        setPadding(source.paddingLeft, source.paddingTop, source.paddingRight, source.paddingBottom)
        setTextColor(source.currentTextColor)
        setAirTopIcon(activity, iconRes, activity.colorIconOnAccent)
        alpha = source.alpha
        translationY = source.translationY
        scaleX = source.scaleX
        scaleY = source.scaleY
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER,
        )
    }

private fun playQuickStatusSwap(
    activity: MainUiHost,
    slot: FrameLayout,
    tab: TextView,
    outgoing: TextView,
    incomingIconRes: Int?,
    finalAlpha: Float,
) {
    // Motion Prompt #060 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#060
    val incoming = copyQuickStatusLabel(activity, tab, incomingIconRes)
    val layer = QuickStatusLayer(activity, incoming, incomingIconRes).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            tab.height,
            Gravity.CENTER,
        )
        clipChildren = true
        clipToPadding = true
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(outgoing)
        addView(incoming)
    }
    slot.addView(layer)
    slot.contentDescription = tab.text
    val travel = activity.dp(7).toFloat()
    incoming.alpha = 0.35f
    incoming.translationY = travel
    incoming.scaleX = 0.97f
    incoming.scaleY = 0.97f
    outgoing.animate().alpha(0f).translationY(-travel)
        .setDuration(115L).setInterpolator(AccelerateInterpolator()).start()
    incoming.animate().alpha(finalAlpha).translationY(0f).scaleX(1f).scaleY(1f)
        .setStartDelay(20L).setDuration(160L).setInterpolator(DecelerateInterpolator())
        .withEndAction {
            if (layer.parent === slot) {
                slot.removeView(layer)
                slot.contentDescription = null
                tab.alpha = finalAlpha
            }
        }.start()
}

private fun updateTabHighlight(activity: MainUiHost, animate: Boolean) = with(activity) {
    val page = currentPage
    tabViews[page]?.post {
        if (currentPage == page && tabBar?.selectionMotion == null) positionTabHighlight(animate)
    }
}

private fun MainUiHost.highlightBounds(): RectF? {
    val page = currentPage
    val selectedTab = tabViews[page] ?: return null
    val highlight = tabHighlight ?: return null
    val row = tabRow ?: return null
    val slot = selectedTab.parent as? View ?: return null
    if (!slot.isAttachedToWindow || !highlight.isAttachedToWindow) return null

    val textWidth = measureTabTextWidth(selectedTab)
    val padding = if (page == Page.FLOATING) AirUiTokens.Layout.BottomTabFloatingPadding else AirUiTokens.Layout.BottomTabDefaultPadding
    val targetWidth = (textWidth + dp(padding)).coerceAtMost(slot.width.toFloat())
    val baseHeight = if (page == Page.FLOATING) AirUiTokens.Layout.BottomTabFloatingHeight else AirUiTokens.Layout.BottomTabDefaultHeight
    val targetHeight = maxOf(dp(baseHeight), selectedTab.height).coerceAtMost(highlight.height)
    val centerX = row.left + slot.left - highlight.left + slot.width / 2f
    val centerY = row.top + slot.top - highlight.top + slot.height / 2f
    return RectF(
        centerX - targetWidth / 2f, centerY - targetHeight / 2f,
        centerX + targetWidth / 2f, centerY + targetHeight / 2f,
    )
}

private fun MainUiHost.positionTabHighlight(animate: Boolean) {
    if (tabBar?.dragging == true) return
    val bounds = highlightBounds() ?: return
    val highlight = tabHighlight ?: return
    highlight.moveTo(
        bounds.centerX(), bounds.centerY(), bounds.width(), bounds.height(),
        animate && highlight.hasPosition, tabRow?.orientation == LinearLayout.VERTICAL,
    )
}

internal fun MainUiHost.prepareTabSelection(): TabSelectionMotion? {
    if (tabBar == null || tabHighlight?.hasPosition != true) return null
    return TabSelectionMotion(this)
}

internal class TabSelectionMotion(private val host: MainUiHost) {
    private val bar = requireNotNull(host.tabBar)
    val page = host.currentPage
    val vertical = host.tabRow?.orientation == LinearLayout.VERTICAL
    private var contents = emptyMap<Page, TabContent>()
    private var labels = emptyList<MovingTabLabel>()
    private var needsLayout = true
    private var fraction = 0f
    private var startFraction = 0f

    init {
        bar.selectionMotion = this
        refresh()
    }

    fun refresh() {
        val targets = host.tabViews.keys.associateWith { host.tabContent(it) }
        if (contents == targets) return
        contents = targets
        startFraction = fraction
        needsLayout = true
        labels = host.tabViews.mapNotNull { (page, label) ->
            val slot = label.parent as? TabSlot ?: return@mapNotNull null
            MovingTabLabel(host, slot, label, targets.getValue(page))
        }
    }

    fun update(fraction: Float) {
        if (bar.selectionMotion !== this) return
        this.fraction = fraction
        if (needsLayout) {
            if (bar.isLayoutRequested) return
            host.highlightBounds()?.let { bounds ->
                host.tabHighlight?.prepareMove(bounds, animate = true, vertical = vertical)
            }
            labels.forEach(MovingTabLabel::measure)
            needsLayout = false
        }
        val local = if (startFraction >= 1f) 1f else
            ((fraction - startFraction) / (1f - startFraction)).coerceIn(0f, 1f)
        host.tabHighlight?.drawProgress(local)
        val progress = mainTabInterpolator.getInterpolation(local)
        labels.forEach { it.draw(progress) }
    }

    fun finish() {
        if (bar.selectionMotion !== this) return
        bar.selectionMotion = null
        labels.forEach(MovingTabLabel::finish)
        host.positionTabHighlight(animate = false)
        if (bar.isLayoutRequested) updateTabHighlight(host, animate = false)
    }
}

private class MovingTabLabel(
    host: MainUiHost,
    private val slot: TabSlot,
    private val label: TextView,
    private val target: TabContent,
) {
    private val row = slot.parent as View
    private val oldLeft = row.left + slot.left
    private val oldTop = row.top + slot.top
    private val oldX = oldLeft + label.left + label.width / 2f + label.translationX
    private val oldY = oldTop + label.top + label.height / 2f + label.translationY
    private val oldAlpha = label.alpha
    private val oldColor = label.currentTextColor
    private val oldScaleX = label.scaleX
    private val oldScaleY = label.scaleY
    private var offsetX = 0f
    private var offsetY = 0f
    private val retiring: BitmapDrawable?

    init {
        val changesContent = label.text.toString() != target.text || label.tag != target.icon ||
            slot.retiringLabel != null || findQuickStatusLayer(slot) != null
        retiring = if (changesContent && slot.isLaidOut && slot.width > 0 && slot.height > 0) {
            val bitmap = createBitmap(slot.width, slot.height)
            slot.draw(Canvas(bitmap))
            bitmap.toDrawable(slot.resources).apply { setBounds(0, 0, slot.width, slot.height) }
        } else null
        slot.replaceRetiringLabel(retiring)
        removeQuickStatusLayer(slot)
        label.animate().cancel()
        label.showTabContent(host, target)
        if (retiring != null) {
            label.alpha = 0f
        } else if (label.currentTextColor != oldColor) {
            label.setTextColor(oldColor)
        }
    }

    fun measure() {
        val left = row.left + slot.left
        val top = row.top + slot.top
        offsetX = oldX - (left + label.left + label.width / 2f)
        offsetY = oldY - (top + label.top + label.height / 2f)
        retiring?.let { image ->
            image.setBounds(
                oldLeft - left, oldTop - top,
                oldLeft - left + image.bitmap.width, oldTop - top + image.bitmap.height,
            )
        }
    }

    fun draw(progress: Float) {
        label.translationX = offsetX * (1f - progress)
        label.translationY = offsetY * (1f - progress)
        if (retiring == null) {
            label.alpha = oldAlpha + (target.alpha - oldAlpha) * progress
            label.scaleX = oldScaleX + (1f - oldScaleX) * progress
            label.scaleY = oldScaleY + (1f - oldScaleY) * progress
            val color = if (progress < AirUiTokens.Motion.MainTabEnterStart) oldColor else target.textColor
            if (label.currentTextColor != color) label.setTextColor(color)
        } else {
            val exit = (progress / AirUiTokens.Motion.MainTabExitEnd).coerceIn(0f, 1f)
            val start = AirUiTokens.Motion.MainTabEnterStart
            val enter = ((progress - start) / (1f - start)).coerceIn(0f, 1f)
            retiring.alpha = ((1f - exit) * 255).toInt()
            if (exit >= 1f && slot.retiringLabel === retiring) slot.replaceRetiringLabel(null)
            label.alpha = target.alpha * enter
            val scale = AirUiTokens.Layout.TabTextSwapScale
            label.scaleX = scale + (1f - scale) * enter
            label.scaleY = label.scaleX
        }
    }

    fun finish() {
        slot.replaceRetiringLabel(null)
        label.translationX = 0f
        label.translationY = 0f
        label.scaleX = 1f
        label.scaleY = 1f
        label.alpha = target.alpha
        label.setTextColor(target.textColor)
    }
}
