package com.andsi.airlyrics.app.host

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.andsi.airlyrics.R
import com.andsi.airlyrics.floating.FloatingWindowRuntimeState
import com.andsi.airlyrics.ui.components.PanelActivation
import com.andsi.airlyrics.ui.components.panelActivation
import com.andsi.airlyrics.ui.layout.WindowLayoutSpec
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

@Suppress("DEPRECATION")
internal class LyricsEditorBottomSheet(
    private val host: MainActivityUiHost,
    private val origin: LocalLyricsEditorOrigin?,
    private val lineEditorVisible: () -> Boolean,
    private val closeLineEditor: () -> Boolean,
    private val onUserDismiss: () -> Unit,
) : BottomSheetDialog(host, R.style.ThemeOverlay_AirLyrics_LyricsSources) {
    private val managesInsets = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    private lateinit var container: FrameLayout
    private lateinit var coordinator: View
    private lateinit var viewport: LyricsEditorViewport
    private var activation = PanelActivation.TOUCH
    private var attached = false
    private var backEnabled = true
    var isClosing = false
        private set

    private val editorBack = object : OnBackPressedCallback(true) {
        override fun handleOnBackStarted(backEvent: BackEventCompat) {
            if ((behavior.state != BottomSheetBehavior.STATE_EXPANDED) || imeVisible() || lineEditorVisible()) return
            viewport.motion?.beginBack()
        }

        override fun handleOnBackProgressed(backEvent: BackEventCompat) {
            viewport.motion?.seekBack(backEvent.progress)
        }

        override fun handleOnBackCancelled() {
            viewport.motion?.cancelBack()
        }

        override fun handleOnBackPressed() {
            if (imeVisible()) {
                viewport.motion?.cancelBack()
                window?.let { WindowCompat.getInsetsController(it, viewport).hide(WindowInsetsCompat.Type.ime()) }
            } else {
                cancel()
            }
        }
    }

    private val dragCallback = object : BottomSheetBehavior.BottomSheetCallback() {
        override fun onStateChanged(bottomSheet: View, newState: Int) {
            if (!isClosing && (newState == BottomSheetBehavior.STATE_DRAGGING)) {
                viewport.motion?.handOffToDrag()
            }
        }

        override fun onSlide(bottomSheet: View, slideOffset: Float) = Unit
    }

    val visibleHeight: Int
        get() = coordinator.height

    fun setEditorContent(view: View, contents: View) {
        setContentView(view)
        container = requireNotNull(findViewById(MaterialR.id.container))
        coordinator = requireNotNull(findViewById(MaterialR.id.coordinator))
        installViewport()

        behavior.apply {
            maxWidth = host.dp(WindowLayoutSpec.LARGE_DIALOG_MAX)
            isDraggableOnNestedScroll = false
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
        val panel: View = requireNotNull(findViewById(MaterialR.id.design_bottom_sheet))
        panel.apply {
            backgroundTintList = null
            background = null
            stateListAnimator = null
            elevation = 0f
            outlineProvider = null
        }
        viewport.motion = LocalLyricsEditorMotion(coordinator, panel, contents) { behavior.expandedOffset }
        behavior.addBottomSheetCallback(dragCallback)
        window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setWindowAnimations(0)
            val softInputMode = if (managesInsets) {
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }
            setSoftInputMode(softInputMode)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        container.fitsSystemWindows = !managesInsets
        coordinator.fitsSystemWindows = !managesInsets
        window?.let { WindowCompat.setDecorFitsSystemWindows(it, !managesInsets) }
        ViewCompat.requestApplyInsets(container)
        attached = true
        registerBack()
        origin?.let { viewport.motion?.open(it.activation) }
    }

    private val focusToken = Any()

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        FloatingWindowRuntimeState.setEditorFocused(focusToken, hasFocus)
    }

    override fun onDetachedFromWindow() {
        FloatingWindowRuntimeState.setEditorFocused(focusToken, focused = false)
        attached = false
        editorBack.remove()
        behavior.removeBottomSheetCallback(dragCallback)
        viewport.motion?.dispose()
        super.onDetachedFromWindow()
    }

    override fun setCancelable(flag: Boolean) {
        val changed = backEnabled != flag
        super.setCancelable(flag)
        backEnabled = flag
        if (attached && changed) registerBack()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) activation = event.panelActivation()
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val previous = activation
        activation = PanelActivation.KEYBOARD
        return try {
            super.dispatchKeyEvent(event)
        } finally {
            activation = previous
        }
    }

    override fun cancel() {
        if (isClosing) return
        if (closeLineEditor()) {
            viewport.motion?.cancelBack()
            if (behavior.state == BottomSheetBehavior.STATE_HIDDEN) behavior.state = BottomSheetBehavior.STATE_EXPANDED
            return
        }
        dismissEditor()
    }

    fun dismissEditor() {
        if (isClosing) return
        isClosing = true
        onUserDismiss()
        val motion = viewport.motion
        if (motion == null || behavior.state == BottomSheetBehavior.STATE_HIDDEN) closeWindow()
        else motion.close(activation, ::closeWindow)
        if (isShowing && imeVisible()) {
            window?.let { WindowCompat.getInsetsController(it, viewport).hide(WindowInsetsCompat.Type.ime()) }
        }
    }

    fun settleForChildWindow() {
        if (!isClosing) viewport.motion?.finishForResize()
    }

    override fun dismiss() {
        super.dismiss()
        if (::viewport.isInitialized && !isShowing) viewport.motion?.dispose()
    }

    fun restoreOriginFocus() {
        if (!isClosing || host.activity.isChangingConfigurations || host.activity.isDestroyed) return
        host.activity.window.decorView.post { origin?.restoreFocus() }
    }

    private fun closeWindow() = super.cancel()

    private fun imeVisible() =
        ViewCompat.getRootWindowInsets(viewport)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    private fun registerBack() {
        editorBack.remove()
        if (backEnabled) {
            // BottomSheetDialog registers its own callback at default priority. Add the editor's
            // afterward so the panel and IME routing share our close path.
            onBackPressedDispatcher.addCallback(editorBack)
        }
    }

    private fun installViewport() {
        viewport = LyricsEditorViewport(context, behavior)
        val index = container.indexOfChild(coordinator)
        val layoutParams = coordinator.layoutParams
        container.removeViewAt(index)
        viewport.addView(coordinator, FrameLayout.LayoutParams(-1, -1))
        container.addView(viewport, index, layoutParams)
        if (managesInsets) {
            ViewCompat.setOnApplyWindowInsetsListener(container) { _, insets ->
                viewport.applyWindowInsets(insets)
                WindowInsetsCompat.CONSUMED
            }
        }
    }
}

@SuppressLint("ViewConstructor")
private class LyricsEditorViewport(
    context: Context,
    private val behavior: BottomSheetBehavior<FrameLayout>,
) : FrameLayout(context) {
    var motion: LocalLyricsEditorMotion? = null
    private var safeInsets = Insets.NONE
    private var insetFrameHeight = 0
    private var imeVisible = false

    fun applyWindowInsets(insets: WindowInsetsCompat) {
        val safe = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.ime(),
        )
        val frameHeight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            insets.toWindowInsets()?.frame?.height ?: 0
        } else 0
        val keyboard = insets.isVisible(WindowInsetsCompat.Type.ime())
        if ((safe == safeInsets) && (frameHeight == insetFrameHeight) && (keyboard == imeVisible)) return
        safeInsets = safe
        insetFrameHeight = frameHeight
        imeVisible = keyboard
        requestLayout()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (oldWidth > 0 && oldHeight > 0) motion?.finishForResize()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // The frame in the inset event may still be the old size when the window is resized.
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val excludedHeight = if (height > 0) (insetFrameHeight - height).coerceAtLeast(0) else 0
        val bottom = (safeInsets.bottom - excludedHeight).coerceAtLeast(0)
        if ((paddingLeft != safeInsets.left) || (paddingTop != safeInsets.top) ||
            (paddingRight != safeInsets.right) || (paddingBottom != bottom)
        ) {
            updatePadding(left = safeInsets.left, top = safeInsets.top, right = safeInsets.right, bottom = bottom)
        }
        val available = (height - safeInsets.top - bottom).coerceAtLeast(0)
        val compact = height < 480f * resources.displayMetrics.density
        behavior.maxHeight = if (imeVisible || compact) available else minOf(available, (height * 0.9f).toInt())
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
