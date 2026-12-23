package com.andsi.airlyrics.ui.components

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import com.andsi.airlyrics.ui.state.bindInteractionScroll
import com.andsi.airlyrics.ui.layout.WindowLayoutSpec
import com.andsi.airlyrics.R

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import com.andsi.airlyrics.design.tokens.EntranceMotion
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import android.widget.TextView
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import com.andsi.airlyrics.ui.insets.remainingTopSystemInset
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.state.InteractionUiRegistry
import com.andsi.airlyrics.ui.theme.AirLyricsPalette
import com.andsi.airlyrics.ui.theme.airLyricsPalette
import com.andsi.airlyrics.design.tokens.AirUiTokens

private const val DEFAULT_POSITIVE_TEXT = "__airlyrics_default_positive__"
private const val DIALOG_ENTER_MS = 180L
private const val DIALOG_ENTER_START_SCALE = 0.94f
private const val DIALOG_ENTER_TRANSLATION_Y_DP = 8
private const val DIALOG_POP_ENTER_MS = 220L
private const val DIALOG_POP_SCALE = 0.94f
private const val DIALOG_EXIT_MS = 150L
private const val DIALOG_EXIT_END_SCALE = 0.98f
private const val DIALOG_EXIT_TRANSLATION_Y_DP = 8

private class AirAnimatedDialog(
    context: Context,
    themeResId: Int,
    val backgroundDimAmount: Float,
    private val exitScale: Float,
) : Dialog(context, themeResId) {
    val targetDimAmount = maxOf(AirUiTokens.Layout.DialogDimAmount, backgroundDimAmount)
    var entrance: ValueAnimator? = null
    var animatedContent: View? = null
    var anchoredMotion: AnchoredDialogMotion? = null
    var coordinatedDim = false
    var onUserDismiss: (() -> Unit)? = null
    var afterUserDismiss: (() -> Unit)? = null
    private var userDismissed = false

    private val exitTranslationYPx = DIALOG_EXIT_TRANSLATION_Y_DP * context.resources.displayMetrics.density
    private var dismissing = false
    private var dimAnimator: ValueAnimator? = null
    val isLeaving get() = dismissing

    fun animateDimTo(amount: Float, durationMs: Long) {
        val dialogWindow = window ?: return
        dimAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            dialogWindow.setDimAmount(amount)
            return
        }
        val startAmount = dialogWindow.attributes.dimAmount
        dimAnimator = ValueAnimator.ofFloat(startAmount, amount).apply {
            duration = durationMs
            interpolator = if (amount > startAmount) DecelerateInterpolator() else AccelerateInterpolator()
            addUpdateListener { dialogWindow.setDimAmount(it.animatedValue as Float) }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (dimAnimator === animation) dimAnimator = null
                    }
                },
            )
            start()
        }
    }

    fun dismissImmediately() {
        entrance?.cancel()
        anchoredMotion?.stop()
        dimAnimator?.cancel()
        animatedContent?.animate()?.cancel()
        afterUserDismiss = null
        super.dismiss()
    }

    fun notifyDismissed() {
        if (userDismissed) afterUserDismiss?.invoke()
        afterUserDismiss = null
    }

    override fun dismiss() {
        if (!dismissing) {
            userDismissed = true
            onUserDismiss?.invoke()
        }
        val content = animatedContent
        if (dismissing) return
        if (content == null || !isShowing) {
            super.dismiss()
            return
        }

        dismissing = true
        entrance?.cancel()
        val reveal = anchoredMotion
        if (reveal != null) {
            window?.let { WindowCompat.getInsetsController(it, content).hide(WindowInsetsCompat.Type.ime()) }
            reveal.exit { super.dismiss() }
            return
        }
        if (!ValueAnimator.areAnimatorsEnabled()) {
            dimAnimator?.cancel()
            content.animate().cancel()
            super.dismiss()
            return
        }
        if (coordinatedDim) animateDimTo(backgroundDimAmount, DIALOG_EXIT_MS)
        content.animate().cancel()
        content.animate()
            .alpha(0f)
            .scaleX(exitScale)
            .scaleY(exitScale)
            .translationY(exitTranslationYPx)
            .setDuration(DIALOG_EXIT_MS)
            .setInterpolator(AccelerateInterpolator())
            .withLayer()
            .withEndAction {
                // Activity recreation can detach the window while this animation
                // is running. Android has already removed the dialog in that case.
                if (window?.decorView?.isAttachedToWindow == true) {
                    super.dismiss()
                }
            }
            .start()
    }
}

internal fun Dialog.dismissAirDialogImmediately() {
    if (this is AirAnimatedDialog) dismissImmediately() else dismiss()
}

internal fun MainUiHost.showAirInfoDialog(
    title: String,
    message: String,
    buttonText: String? = null,
): Dialog {
    return showAirDialog(
        title = title,
        message = message,
        positiveText = buttonText ?: getString(R.string.ui_ok),
    )
}

internal fun MainUiHost.showAirConfirmDialog(
    title: String,
    message: String,
    positiveText: String,
    negativeText: String? = null,
    onNegative: () -> Unit = {},
    onPositive: () -> Unit,
): Dialog {
    return showAirDialog(
        title = title,
        message = message,
        positiveText = positiveText,
        negativeText = negativeText ?: getString(R.string.ui_cancel),
        onPositive = onPositive,
        onNegative = onNegative,
    )
}

internal fun Activity.showAirConfirmDialog(
    interactionUi: InteractionUiRegistry,
    palette: AirLyricsPalette,
    dark: Boolean,
    title: String,
    message: String,
    positiveText: String,
    onNegative: () -> Unit,
    onPositive: () -> Unit,
): Dialog = presentAirDialog(
    activity = this,
    interactionUi = interactionUi,
    palette = palette,
    isDarkTheme = { dark },
    styleButton = { button, tone -> applyAirTonalButtonStyle(button, airTonalButtonStyle(tone)) },
    title = title,
    message = message,
    positiveText = positiveText,
    negativeText = getString(R.string.ui_cancel),
    onNegative = onNegative,
    onPositive = onPositive,
    coordinatedDim = true,
    cancelOnBackdrop = true,
)

internal fun MainUiHost.showAirDialog(
    title: String?,
    message: String? = null,
    positiveText: String? = DEFAULT_POSITIVE_TEXT,
    negativeText: String? = null,
    headerAction: (LinearLayout.() -> Unit)? = null,
    body: (LinearLayout.() -> Unit)? = null,
    useOuterScroll: Boolean = true,
    maxWidthDp: Int = if (useOuterScroll) WindowLayoutSpec.DIALOG_MAX else WindowLayoutSpec.LARGE_DIALOG_MAX,
    afterUserDismiss: () -> Unit = {},
    scrollStateKey: String? = null,
    onNegative: () -> Unit = {},
    onUserDismiss: () -> Unit = {},
    onPositive: () -> Unit = {},
    coordinatedDim: Boolean = false,
    popIn: Boolean = false,
    showCloseButton: Boolean = false,
    titleView: View? = null,
    preferredHeightDp: Int? = null,
    revealFrom: View? = null,
    onRevealProgress: ((Float) -> Unit)? = null,
): Dialog {
    dismissMessage()
    return presentAirDialog(
        activity = activity,
        interactionUi = interactionUi,
        palette = airLyricsPalette,
        isDarkTheme = ::isDarkTheme,
        styleButton = { button, tone -> styleAirTonalButton(button, tone) },
        title = title,
        message = message,
        positiveText = positiveText,
        negativeText = negativeText,
        headerAction = headerAction,
        body = body,
        useOuterScroll = useOuterScroll,
        maxWidthDp = maxWidthDp,
        afterUserDismiss = afterUserDismiss,
        bindScrollState = scrollStateKey?.let { key -> { scroll -> bindInteractionScroll(scroll, key) } },
        onNegative = onNegative,
        onUserDismiss = onUserDismiss,
        onPositive = onPositive,
        coordinatedDim = coordinatedDim,
        popIn = popIn,
        showCloseButton = showCloseButton,
        titleView = titleView,
        preferredHeightDp = preferredHeightDp,
        revealFrom = revealFrom,
        onRevealProgress = onRevealProgress,
    )
}

@Suppress("DEPRECATION")
private fun Context.presentAirDialog(
    activity: Activity,
    interactionUi: InteractionUiRegistry,
    palette: AirLyricsPalette,
    isDarkTheme: () -> Boolean,
    styleButton: (TextView, AirTonalButtonTone) -> Unit,
    title: String?,
    message: String?,
    positiveText: String?,
    negativeText: String?,
    headerAction: (LinearLayout.() -> Unit)? = null,
    body: (LinearLayout.() -> Unit)? = null,
    useOuterScroll: Boolean = true,
    maxWidthDp: Int = WindowLayoutSpec.DIALOG_MAX,
    afterUserDismiss: () -> Unit = {},
    bindScrollState: ((View) -> Unit)? = null,
    onNegative: () -> Unit,
    onUserDismiss: () -> Unit = {},
    onPositive: () -> Unit,
    coordinatedDim: Boolean = false,
    popIn: Boolean = false,
    showCloseButton: Boolean = false,
    titleView: View? = null,
    preferredHeightDp: Int? = null,
    revealFrom: View? = null,
    onRevealProgress: ((Float) -> Unit)? = null,
    cancelOnBackdrop: Boolean = false,
): Dialog {
    val synchronizeDim = coordinatedDim || revealFrom != null
    val enterMs = if (popIn) DIALOG_POP_ENTER_MS else DIALOG_ENTER_MS
    val startScale = if (popIn) DIALOG_POP_SCALE else DIALOG_ENTER_START_SCALE
    // WindowManager uses the top dimming window, rather than adding each window's dim.
    // Keep the lower modal's shade when a confirmation takes over.
    val dialog = AirAnimatedDialog(
        this,
        android.R.style.Theme_Translucent_NoTitleBar,
        interactionUi.maxShowingDimAmount(),
        exitScale = if (popIn) DIALOG_POP_SCALE else DIALOG_EXIT_END_SCALE,
    )
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.coordinatedDim = synchronizeDim

    val panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(AirUiTokens.Space.DialogH), dp(AirUiTokens.Space.DialogTop), dp(AirUiTokens.Space.DialogH), dp(AirUiTokens.Space.DialogBottom))
        background = GradientDrawable().apply {
            cornerRadius = dp(AirUiTokens.Radius.Dialog).toFloat()
            setColor(palette.card)
            setStroke(dp(AirUiTokens.Stroke.Hairline), palette.stroke)
        }

        if (titleView != null || !title.isNullOrBlank() || headerAction != null || showCloseButton) {
            val heading = titleView ?: TextView(this@presentAirDialog).apply {
                text = title.orEmpty()
                textSize = AirUiTokens.TextSize.DialogTitle
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.textStrong)
            }
            val actionGroup = headerAction?.let { create ->
                LinearLayout(this@presentAirDialog).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    create()
                }
            }
            val iconOnly = actionGroup != null && (0 until actionGroup.childCount).all {
                actionGroup.getChildAt(it) !is TextView
            }
            val endAction = if (showCloseButton) dialogCloseButton(palette, dialog::dismiss) else actionGroup.takeIf { iconOnly }
            addView(adaptiveHeader(heading, actionGroup.takeUnless { it === endAction }, endAction))
        }

        if (!message.isNullOrBlank()) {
            addView(
                TextView(this@presentAirDialog).apply {
                    text = message
                    textSize = AirUiTokens.TextSize.Body
                    setTextColor(palette.textMuted)
                    setLineSpacing(dp(AirUiTokens.Space.Xs).toFloat(), 1f)
                    setPadding(0, dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs), 0, dp(AirUiTokens.Space.Sm))
                },
            )
        }

        body?.invoke(this)

        val resolvedPositiveText = if (positiveText == DEFAULT_POSITIVE_TEXT) getString(R.string.ui_ok) else positiveText
        if (!resolvedPositiveText.isNullOrBlank() || !negativeText.isNullOrBlank()) {
            addView(
                AdaptiveGridLayout(this@presentAirDialog, 2, dp(AirUiTokens.Space.Xl), dp(AirUiTokens.Space.Xl), fillCells = false).apply {
                    setPadding(0, dp(AirUiTokens.Space.CardV), 0, 0)

                    if (!negativeText.isNullOrBlank()) {
                        addView(
                            dialogButton(negativeText, AirTonalButtonTone.DEFAULT, styleButton) {
                                onNegative()
                                dialog.dismiss()
                            },
                        )
                    }

                    if (!resolvedPositiveText.isNullOrBlank()) {
                        addView(
                            dialogButton(resolvedPositiveText, AirTonalButtonTone.SELECTED, styleButton) {
                                onPositive()
                                dialog.dismiss()
                            },
                        )
                    }
                },
            )
        }
    }

    // Internal lists keep their own viewport. The outer scroll is a fallback when even
    // the heading and actions exceed the window (large fonts, landscape or the IME).
    val boundedBodies = if (useOuterScroll) emptyList() else (0 until panel.childCount)
        .map { panel.getChildAt(it) }
        .filter { (it.layoutParams as? LinearLayout.LayoutParams)?.weight?.let { weight -> weight > 0f } == true }
        .map { it to it.layoutParams.height }
    val animatedContent: View = object : NestedScrollView(this) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (boundedBodies.isNotEmpty() && MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED) {
                panel.measure(widthMeasureSpec, MeasureSpec.UNSPECIFIED)
                val fixedHeight = panel.measuredHeight - boundedBodies.sumOf { it.first.measuredHeight }
                val remaining = (MeasureSpec.getSize(heightMeasureSpec) - fixedHeight).coerceAtLeast(0) / boundedBodies.size
                boundedBodies.forEach { (body, preferredHeight) ->
                    val height = remaining.coerceIn(minOf(dp(96), preferredHeight), preferredHeight)
                    if (body.layoutParams.height != height) {
                        body.layoutParams.height = height
                        panel.forceLayout()
                    }
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }.apply {
        applyAirScrollbar(palette)
        isFillViewport = false
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER,
        )
        addView(panel)
    }
    bindScrollState?.invoke(animatedContent)
    if (revealFrom == null) animatedContent.apply {
        val animateEntry = ValueAnimator.areAnimatorsEnabled()
        alpha = if (animateEntry) 0f else 1f
        scaleX = if (animateEntry) startScale else 1f
        scaleY = if (animateEntry) startScale else 1f
        translationY = if (animateEntry) dp(DIALOG_ENTER_TRANSLATION_Y_DP).toFloat() else 0f
    }

    var safeLeft = 0
    var safeTop = 0
    var safeRight = 0
    var safeBottom = 0
    val root = object : FrameLayout(this) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val rootPadding = dp(if ((width - safeLeft - safeRight) / resources.displayMetrics.density < 600f) 12 else 24)
            setPadding(rootPadding + safeLeft, rootPadding + safeTop, rootPadding + safeRight, rootPadding + safeBottom)
            val available = (width - paddingLeft - paddingRight).coerceAtLeast(0)
            animatedContent.layoutParams.width = available.coerceAtMost(dp(maxWidthDp))
            if (preferredHeightDp != null) {
                val availableHeight = (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom).coerceAtLeast(0)
                animatedContent.layoutParams.height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                    dp(preferredHeightDp)
                } else {
                    minOf(dp(preferredHeightDp), availableHeight)
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }.apply {
        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            if (revealFrom != null && dialog.isLeaving) return@setOnApplyWindowInsetsListener insets
            val safeInsets = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
            )
            safeLeft = safeInsets.left
            safeTop = view.remainingTopSystemInset(safeInsets.top)
            safeRight = safeInsets.right
            safeBottom = safeInsets.bottom
            view.requestLayout()
            insets
        }
        if (cancelOnBackdrop) {
            setOnClickListener { if (!dialog.isLeaving) dialog.cancel() }
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(animatedContent)
    }

    val anchoredMotion = revealFrom?.let { anchor ->
        AnchoredDialogMotion(anchor, root, animatedContent, panel, dp(AirUiTokens.Radius.Dialog).toFloat()) { amount ->
            onRevealProgress?.invoke(amount)
            dialog.window?.setDimAmount(
                dialog.backgroundDimAmount + (dialog.targetDimAmount - dialog.backgroundDimAmount) * amount,
            )
        }
    }
    dialog.anchoredMotion = anchoredMotion
    if (anchoredMotion != null) {
        root.doOnPreDraw {
            if (dialog.isShowing && !dialog.isLeaving) anchoredMotion.enter()
        }
    }
    dialog.window?.applyAirDialogSystemBars(isDarkTheme())
    dialog.window?.apply {
        if (synchronizeDim) setWindowAnimations(0)
        addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setDimAmount(if (synchronizeDim) dialog.backgroundDimAmount else dialog.targetDimAmount)
    }
    dialog.animatedContent = animatedContent
    dialog.setContentView(root)
    dialog.setOnCancelListener { onNegative() }
    dialog.setOnShowListener {
        dialog.window?.apply {
            applyAirDialogSystemBars(isDarkTheme())
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            if (!synchronizeDim || !ValueAnimator.areAnimatorsEnabled()) {
                setDimAmount(dialog.targetDimAmount)
            }
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        root.post {
            if (!dialog.isShowing || dialog.isLeaving) return@post
            ViewCompat.requestApplyInsets(root)
            if (anchoredMotion != null) return@post
            if (coordinatedDim) dialog.animateDimTo(dialog.targetDimAmount, enterMs)
            if (!ValueAnimator.areAnimatorsEnabled()) {
                animatedContent.alpha = 1f
                animatedContent.scaleX = 1f
                animatedContent.scaleY = 1f
                animatedContent.translationY = 0f
                return@post
            }
            val travel = dp(DIALOG_ENTER_TRANSLATION_Y_DP).toFloat()
            val layers = List(panel.childCount) { panel.getChildAt(it) }
            val opacity = layers.map { it.alpha }
            val positions = layers.map { it.translationY }
            val curve = if (maxWidthDp > WindowLayoutSpec.DIALOG_MAX) EntranceMotion.ease else EntranceMotion.panel
            dialog.entrance = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = enterMs
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val fraction = it.animatedFraction
                    val time = fraction * enterMs
                    val remaining = 1f - curve.getInterpolation(fraction)
                    animatedContent.alpha = EntranceMotion.ease.getInterpolation(
                        (time / AirUiTokens.Motion.InputDialogFadeInMs).coerceAtMost(1f),
                    )
                    animatedContent.scaleX = 1f - (1f - startScale) * remaining
                    animatedContent.scaleY = animatedContent.scaleX
                    animatedContent.translationY = travel * remaining
                    val content = EntranceMotion.ease.getInterpolation(((time - 25f) / 110f).coerceIn(0f, 1f))
                    layers.forEachIndexed { index, child ->
                        child.alpha = opacity[index] * content
                        child.translationY = positions[index] + travel * (1f - content)
                    }
                }
            }
            dialog.entrance?.start()
        }
    }
    dialog.afterUserDismiss = afterUserDismiss
    dialog.onUserDismiss = {
        if (!interactionUi.releasing && !activity.isChangingConfigurations && !activity.isDestroyed) onUserDismiss()
    }
    interactionUi.register(dialog, dialog::dismissImmediately)
    var unregisterBack: (() -> Unit)? = null
    dialog.setOnDismissListener {
        unregisterBack?.invoke()
        interactionUi.forget(dialog)
        dialog.notifyDismissed()
    }
    dialog.show()
    if (anchoredMotion == null) interactionUi.recede(activity.findViewById(android.R.id.content))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        unregisterBack = anchoredMotion?.registerBack(dialog)
    }
    return dialog
}

@Suppress("DEPRECATION")
private fun Window.applyAirDialogSystemBars(dark: Boolean) {
    setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
    WindowCompat.setDecorFitsSystemWindows(this, false)
    statusBarColor = Color.TRANSPARENT
    navigationBarColor = Color.TRANSPARENT
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        isStatusBarContrastEnforced = false
        isNavigationBarContrastEnforced = false
    }
    WindowCompat.getInsetsController(this, decorView).apply {
        isAppearanceLightStatusBars = !dark
        isAppearanceLightNavigationBars = !dark
    }
}

private fun Context.dialogCloseButton(palette: AirLyricsPalette, onClick: () -> Unit): ImageButton {
    val size = dp(AirUiTokens.Layout.IconTouchSize)
    val inset = (size - dp(AirUiTokens.Layout.DialogCloseSize)) / 2
    return ImageButton(this).apply {
        layoutParams = ViewGroup.LayoutParams(size, size)
        background = InsetDrawable(
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.surfaceLight)
            },
            inset,
        )
        setPadding(0, 0, 0, 0)
        setImageResource(R.drawable.ic_air_close)
        imageTintList = ColorStateList.valueOf(palette.textMuted)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = getString(R.string.ui_close)
        isFocusable = true
        enableSoftPressFeedback(AirUiTokens.Motion.StrongPressScale)
        setOnClickListener { onClick() }
    }
}

private fun Context.dialogButton(
    text: String,
    tone: AirTonalButtonTone,
    styleButton: (TextView, AirTonalButtonTone) -> Unit,
    onClick: () -> Unit,
): TextView {
    return TextView(this).apply {
        this.text = text
        textSize = AirUiTokens.TextSize.Body
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(AirUiTokens.Space.CardV), dp(AirUiTokens.Space.Xxl), dp(AirUiTokens.Space.CardV), dp(AirUiTokens.Space.Xxl))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            setMargins(dp(AirUiTokens.Space.Xl), 0, 0, 0)
        }
        styleButton(this, tone)
        enableSoftPressFeedback(AirUiTokens.Motion.StrongPressScale)
        setOnClickListener { onClick() }
    }
}

private fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()
