package com.andsi.airlyrics.ui.pages.settings

import android.annotation.SuppressLint
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.PointF
import android.widget.HorizontalScrollView
import android.view.Gravity
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.andsi.airlyrics.design.tokens.EntranceMotion
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.components.AirTonalButtonTone
import com.andsi.airlyrics.ui.components.airTonalButtonStyle
import com.andsi.airlyrics.ui.components.enableSoftPressFeedback
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.colorTextStrong

internal fun orderedLyricsSourceOptions(
    selectedSources: List<LyricsSearchSource>,
    sourceOptions: List<LyricsSearchSource>,
): List<LyricsSearchSource> {
    val options = sourceOptions.distinct()
    val selected = selectedSources.distinct().filter { it in options }
    return selected + options.filterNot { it in selected }
}

@SuppressLint("ViewConstructor")
internal class LyricsSourceOptionButton(
    private val host: MainUiHost,
    val source: LyricsSearchSource,
    compactTitle: String,
    private val spicyConfigured: () -> Boolean = { com.andsi.airlyrics.core.model.LyricsSourceCapability.spicyConfigured(com.andsi.airlyrics.BuildConfig.SPICY_CLIENT_KEY) },
) : FrameLayout(host) {
    private var selectedPriority: Int? = null
    private var rankMotion: RankMotion? = null
    private val unfold = OvershootInterpolator(2.6f)

    private class RankMotion(
        val target: String,
        val startScale: Float,
        val replacing: Boolean,
        val titleX: Float,
        val digitX: Float,
    )

    internal val hasRankMotion get() = rankMotion != null

    private val titleView = TextView(host).apply {
        text = compactTitle
        gravity = Gravity.CENTER
        textSize = AirUiTokens.TextSize.BodySmall
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        isSingleLine = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val priorityLabel = TextView(host).apply {
        gravity = Gravity.CENTER
        textSize = AirUiTokens.TextSize.Tiny
        typeface = Typeface.DEFAULT
        includeFontPadding = false
        setTextColor(host.colorTextStrong)
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val contentRow = LinearLayout(host).apply {
        clipChildren = false
        clipToPadding = false
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    init {
        tag = source
        isClickable = true
        isFocusable = true
        clipChildren = false
        clipToPadding = false
        enableSoftPressFeedback(AirUiTokens.Motion.OptionPressScale)

        contentRow.addView(
            priorityLabel,
            LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
            ),
        )
        contentRow.addView(
            titleView,
            LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
            ),
        )
        addView(
            contentRow,
            LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ),
        )
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    fun render(
        selectedPriority: Int?,
        fullTitle: String,
        deferHighlight: Boolean = false,
    ) {
        val target = selectedPriority?.let {
            String.format(resources.configuration.locales[0], "%d", it)
        }.orEmpty()
        if (!deferHighlight || !isLaidOut || !ValueAnimator.areAnimatorsEnabled()) {
            rankMotion = null
        } else if ((this.selectedPriority != selectedPriority) || (rankMotion != null)) {
            rankMotion = RankMotion(
                target,
                if (priorityLabel.isVisible) priorityLabel.scaleX else 0f,
                priorityLabel.text.toString() != target,
                contentRow.left + titleView.x,
                contentRow.left + priorityLabel.x,
            )
        }
        this.selectedPriority = selectedPriority
        val configured = (source != LyricsSearchSource.SPICY) || spicyConfigured()
        isEnabled = configured || selectedPriority != null
        alpha = if (configured) 1f else AirUiTokens.Button.DisabledAlpha
        val selected = selectedPriority != null
        contentDescription = fullTitle
        val motion = rankMotion
        if (motion == null) {
            finishRank(target)
        } else {
            if (motion.startScale == 0f) {
                priorityLabel.text = target
                priorityLabel.scaleX = 0f
            }
            priorityLabel.layoutParams = (priorityLabel.layoutParams as LinearLayout.LayoutParams).apply {
                // Reserve the final title width while the departing digit folds away.
                marginEnd = if (selected) 0 else -priorityLabel.width
            }
        }
        titleView.layoutParams = (titleView.layoutParams as LinearLayout.LayoutParams).apply {
            marginStart = host.dp(if (selected) AirUiTokens.Space.Sm else 0)
        }
        ViewCompat.setStateDescription(
            this,
            if (selectedPriority != null) {
                host.getString(R.string.ui_lyrics_source_selected_priority_state, selectedPriority)
            } else {
                host.getString(R.string.ui_lyrics_source_not_selected_state)
            },
        )
        applySelectionHighlight(selected && (!deferHighlight || isSelected))
    }

    internal fun animateRank(time: Float, remaining: Float) {
        val motion = rankMotion ?: return
        val removing = motion.target.isEmpty()
        val handoff = 0.36f
        val folding = removing || (motion.replacing && (time < handoff))
        val scale = if (folding) {
            val fold = (time / handoff).coerceAtMost(1f)
            motion.startScale * (1f - (fold * fold))
        } else {
            if (!android.text.TextUtils.equals(priorityLabel.text, motion.target)) {
                priorityLabel.text = motion.target
            }
            val start = if (motion.replacing) 0f else motion.startScale
            val enter = ((time - handoff) / (1f - handoff)).coerceAtLeast(0f)
            start + ((1f - start) * unfold.getInterpolation(enter))
        }
        titleView.translationX = (motion.titleX - contentRow.left - titleView.left) * remaining
        priorityLabel.apply {
            val offset = motion.digitX - contentRow.left - left
            translationX = when {
                removing -> offset
                motion.startScale == 0f -> 0f
                else -> offset * remaining
            }
            scaleX = scale
            scaleY = 1f + ((1f - scale) * 0.22f)
            rotation = (1f - scale) * (if (folding) 12f else -12f)
        }
    }

    private fun finishRank(target: String) {
        rankMotion = null
        titleView.translationX = 0f
        priorityLabel.apply {
            if (text.toString() != target) text = target
            translationX = 0f
            scaleX = 1f
            scaleY = 1f
            rotation = 0f
            val params = layoutParams as LinearLayout.LayoutParams
            if (params.marginEnd != 0) {
                params.marginEnd = 0
                layoutParams = params
            }
        }
    }

    internal fun settleSelectionHighlight() {
        rankMotion?.let { finishRank(it.target) }
        applySelectionHighlight(selectedPriority != null)
    }

    private fun applySelectionHighlight(selected: Boolean) {
        isSelected = selected
        val tone = if (selected) AirTonalButtonTone.SOURCE_SELECTED else AirTonalButtonTone.DEFAULT
        val style = host.airTonalButtonStyle(tone)
        titleView.setTextColor(style.textColor)
        priorityLabel.setTextColor(style.textColor)
        priorityLabel.visibility = when {
            rankMotion != null -> VISIBLE
            selectedPriority == null -> GONE
            selected -> VISIBLE
            else -> INVISIBLE
        }
        background = GradientDrawable().apply {
            cornerRadius = host.dp(AirUiTokens.Radius.Md).toFloat()
            setColor(style.fillColor)
            setStroke(host.dp(style.strokeWidthDp), style.strokeColor)
        }
    }
}

@SuppressLint("ViewConstructor")
internal class LyricsSourceOrderRow(
    private val host: MainUiHost,
) : HorizontalScrollView(host) {
    private val sourceStrip = LinearLayout(host).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private var reorderAnimator: AnimatorSet? = null
    private var pendingPreDrawListener: ViewTreeObserver.OnPreDrawListener? = null
    private var reorderGeneration = 0L

    init {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        addView(sourceStrip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        clipChildren = true
        clipToPadding = false
        layoutParams = LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = host.dp(AirUiTokens.Space.Xl)
        }
    }

    fun setSourceOrder(
        orderedButtons: List<LyricsSourceOptionButton>,
        animate: Boolean,
    ) {
        require(orderedButtons.distinct().size == orderedButtons.size) {
            "Lyrics source buttons must be unique"
        }
        orderedButtons.forEach { button ->
            require(button.parent == null || button.parent === sourceStrip) {
                "Lyrics source button already belongs to another parent"
            }
        }

        val currentOrder = (0 until sourceStrip.childCount).map { index -> sourceStrip.getChildAt(index) }
        if ((currentOrder == orderedButtons) && orderedButtons.none { it.hasRankMotion }) {
            prepareButtonLayout(orderedButtons)
            if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
                cancelPendingReorder(settle = true)
            } else if (reorderAnimator == null && pendingPreDrawListener == null) {
                settleButtons()
            }
            return
        }

        val oldVisualPositions = orderedButtons
            .filter { it.parent === sourceStrip }
            .associateWith { PointF(it.x, it.y) }
        val shouldAnimate = animate &&
            isAttachedToWindow &&
            isLaidOut &&
            width > 0 &&
            ValueAnimator.areAnimatorsEnabled() &&
            oldVisualPositions.size == orderedButtons.size

        cancelPendingReorder(settle = false)

        currentOrder.filterNot { it in orderedButtons }.forEach(sourceStrip::removeView)
        orderedButtons.filter { it.parent == null }.forEach(sourceStrip::addView)
        orderedButtons.forEach(sourceStrip::bringChildToFront)
        prepareButtonLayout(orderedButtons)

        if (!shouldAnimate) {
            settleButtons()
            return
        }

        val generation = ++reorderGeneration
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (viewTreeObserver.isAlive) {
                    viewTreeObserver.removeOnPreDrawListener(this)
                }
                if (pendingPreDrawListener === this) {
                    pendingPreDrawListener = null
                }
                if (generation != reorderGeneration) {
                    return true
                }
                if (!isAttachedToWindow) {
                    settleButtons()
                    return true
                }
                startReorderAnimation(orderedButtons, oldVisualPositions, generation)
                return true
            }
        }
        pendingPreDrawListener = listener
        viewTreeObserver.addOnPreDrawListener(listener)
        requestLayout()
    }

    internal fun displayedSources(): List<LyricsSearchSource> =
        (0 until sourceStrip.childCount).map { index ->
            (sourceStrip.getChildAt(index) as LyricsSourceOptionButton).source
        }

    override fun onDetachedFromWindow() {
        cancelPendingReorder(settle = true)
        super.onDetachedFromWindow()
    }

    private fun prepareButtonLayout(buttons: List<LyricsSourceOptionButton>) {
        buttons.forEachIndexed { index, button ->
            button.layoutParams = LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = if (index < buttons.lastIndex) host.dp(AirUiTokens.Space.Lg) else 0 }
            button.minimumWidth = host.dp(76)
            button.minimumHeight = host.dp(AirUiTokens.Layout.LyricsSourceButtonHeight)
            button.setPadding(host.dp(AirUiTokens.Space.Lg), host.dp(AirUiTokens.Space.Sm), host.dp(AirUiTokens.Space.Lg), host.dp(AirUiTokens.Space.Sm))
        }
    }

    private fun startReorderAnimation(
        buttons: List<LyricsSourceOptionButton>,
        oldVisualPositions: Map<LyricsSourceOptionButton, PointF>,
        generation: Long,
    ) {
        val offsets = buttons.map { button ->
            val old = oldVisualPositions.getValue(button)
            PointF(old.x - button.left, old.y - button.top)
        }
        fun frame(time: Float) {
            val remaining = 1f - EntranceMotion.ease.getInterpolation(time)
            buttons.forEachIndexed { index, button ->
                button.translationX = offsets[index].x * remaining
                button.translationY = offsets[index].y * remaining
                button.animateRank(time, remaining)
            }
        }
        frame(0f)
        val clock = ValueAnimator.ofFloat(0f, 1f).apply {
            interpolator = LinearInterpolator()
            addUpdateListener { frame(it.animatedFraction) }
        }
        reorderAnimator = AnimatorSet().apply {
            duration = AirUiTokens.Motion.LyricsSourceReorderMs
            playTogether(clock)
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (reorderAnimator !== animation || generation != reorderGeneration) return
                        reorderAnimator = null
                        settleButtons()
                    }
                },
            )
            start()
        }
    }

    private fun cancelPendingReorder(settle: Boolean) {
        reorderGeneration++
        pendingPreDrawListener?.let { listener ->
            if (viewTreeObserver.isAlive) {
                viewTreeObserver.removeOnPreDrawListener(listener)
            }
        }
        pendingPreDrawListener = null
        reorderAnimator?.removeAllListeners()
        reorderAnimator?.cancel()
        reorderAnimator = null
        if (settle) settleButtons()
    }

    private fun settleButtons() {
        for (index in 0 until sourceStrip.childCount) {
            sourceStrip.getChildAt(index).translationX = 0f
            sourceStrip.getChildAt(index).translationY = 0f
            (sourceStrip.getChildAt(index) as LyricsSourceOptionButton).settleSelectionHighlight()
        }
    }
}
