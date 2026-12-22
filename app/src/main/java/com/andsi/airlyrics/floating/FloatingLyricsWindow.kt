package com.andsi.airlyrics.floating

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Region
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.TextView
import androidx.core.graphics.drawable.toDrawable
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.color.AirColorUtils
import com.andsi.airlyrics.core.model.FloatingLyricsLayout
import com.andsi.airlyrics.core.model.FloatingLyricsStyle
import com.andsi.airlyrics.core.model.FloatingPosition
import com.andsi.airlyrics.design.RotatingContentLayout
import com.andsi.airlyrics.design.tokens.EntranceMotion
import com.andsi.airlyrics.settings.store.FloatingLyricsFontStore
import com.andsi.airlyrics.settings.store.FloatingLyricsStyleStore
import kotlin.math.abs
import kotlin.math.roundToInt

internal class FloatingLyricsWindow(
    private val context: Context,
    private val windowAreaProvider: (() -> FloatingWindowArea)? = null,
    private val onPreviewStyleChanged: ((FloatingLyricsStyle, FloatingLyricsStyle) -> Unit)? = null,
    private val onVisibilityChanged: (Boolean) -> Unit,
) {
    private val windowContext = if (Build.VERSION.SDK_INT >= 30) {
        val manager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        context.createDisplayContext(manager.defaultDisplay)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    } else context
    private val windowManager = windowContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var content: OverlayContent? = null
    private val lyricsView get() = content?.lyrics
    private var overlayDialog: Dialog? = null
    private var params: WindowManager.LayoutParams? = null
    private var position: FloatingPosition? = null
    private var positionUsesLegacyBasis = false
    private var geometry: FloatingWindowGeometry? = null
    private var gestureActive = false
    private var dragging = false
    private var layoutRefreshPosted = false
    private var remapPending = false
    private var areaRefreshPending = false
    private var dragRelayoutPending = false
    private var dragInsetsRefreshPosted = false
    private data class StylePreview(
        val source: Any,
        val transform: (FloatingLyricsStyle) -> FloatingLyricsStyle,
    )
    private var stylePreview: StylePreview? = null
    private var stylePreviewPosted = false
    private val refreshPreviewStyle = Runnable {
        stylePreviewPosted = false
        updatePreviewStyle()
    }
    private val refreshLayout = Runnable {
        val remap = remapPending
        val refreshArea = areaRefreshPending
        layoutRefreshPosted = false
        remapPending = false
        areaRefreshPending = false
        updateLayout(remap, refreshArea)
    }
    private val refreshDragInsets = Runnable {
        dragInsetsRefreshPosted = false
        scheduleLayout(refreshArea = true)
    }
    private val commitMeasuredSize = ViewTreeObserver.OnPreDrawListener {
        val frame = content ?: return@OnPreDrawListener true
        val current = geometry ?: return@OnPreDrawListener true
        val layoutParams = params ?: return@OnPreDrawListener true
        val width = frame.preferredWidth
        val height = frame.preferredHeight
        if ((width == current.width) && (height == current.height)) return@OnPreDrawListener true

        // The current surface still has its old bounds. Let WindowManager resize it before drawing.
        runCatching {
            val area = if (Build.VERSION.SDK_INT < 30) availableWindowArea(frame) else current.area
            val next = if (area == current.area) {
                current.copy(width = width, height = height)
            } else {
                measureGeometry(frame, area)
            }
            !updateGeometry(frame, layoutParams, next, remap = false)
        }.getOrElse {
            Log.w("FloatingLyricsWindow", "Unable to resize overlay", it)
            hideAfterFailure()
            false
        }
    }

    fun onConfigurationChanged() {
        gestureActive = false
        dragRelayoutPending = false
        scheduleLayout(remap = true, refreshArea = true)
    }

    private fun onInsetsApplied() {
        val mayBeFromDrag = gestureActive && (dragRelayoutPending || dragInsetsRefreshPosted)
        dragRelayoutPending = false
        if (!mayBeFromDrag) {
            scheduleLayout(refreshArea = true)
        } else if (!areaRefreshPending && !dragInsetsRefreshPosted) {
            // A move and a display inset change can share one dispatch, and local insets can clip the change.
            dragInsetsRefreshPosted = lyricsView?.postDelayed(refreshDragInsets, DRAG_INSETS_REFRESH_DELAY_MS) == true
        }
    }

    private fun scheduleLayout(remap: Boolean = false, refreshArea: Boolean = false) {
        val view = lyricsView ?: return
        remapPending = remapPending || remap
        areaRefreshPending = areaRefreshPending || refreshArea
        if (refreshArea && dragInsetsRefreshPosted) {
            view.removeCallbacks(refreshDragInsets)
            dragInsetsRefreshPosted = false
        }
        if (!layoutRefreshPosted) layoutRefreshPosted = view.post(refreshLayout)
    }

    private var startX = 0
    private var startY = 0
    private var touchStartX = 0f
    private var touchStartY = 0f

    val textView: TextView?
        get() = lyricsView

    val isVisible: Boolean
        get() = lyricsView != null

    internal val renderedStyle: FloatingLyricsStyle?
        get() = content?.style

    fun show(): Boolean {
        if (!Settings.canDrawOverlays(context)) {
            hideAfterFailure()
            return false
        }

        lyricsView?.let {
            val refreshed = applyStyle()
            if (refreshed) onVisibilityChanged(true)
            return refreshed
        }

        // A Window is required for public, rounded background blur. Blur-behind on
        // LayoutParams would blur the entire screen rather than just the bubble.
        val dialog = if (Build.VERSION.SDK_INT >= 31) {
            Dialog(windowContext, R.style.Theme_AirLyrics_FloatingOverlay).apply {
                setCancelable(false)
                setCanceledOnTouchOutside(false)
            }
        } else null
        val view = FloatingLyricsTextView(windowContext).apply {
            text = this@FloatingLyricsWindow.context.getString(R.string.ui_waiting_for_media_message)
            includeFontPadding = false
        }

        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            windowFlagsForCurrentBehavior(),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 30) {
                setFitInsetsIgnoringVisibility(true)
            }
        }

        view.setOnTouchListener(::handleTouch)

        return runCatching {
            val style = FloatingLyricsStyleStore.getStyle(context)
            val frame = OverlayContent(view, style)
            content = frame
            overlayDialog = dialog
            position = FloatingLyricsStyleStore.getRelativePosition(context)
            positionUsesLegacyBasis = position != null && FloatingLyricsStyleStore.usesLegacyVerticalPosition(context)
            if (dialog != null) {
                val window = requireNotNull(dialog.window)
                window.attributes = layoutParams
                val attributes = window.attributes
                params = attributes
                dialog.setContentView(
                    frame,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                applyStyle(frame, style)
                window.decorView.setPadding(0, 0, 0, 0)
                applyGeometry(frame, attributes, measureGeometry(frame, availableWindowArea(frame)), remap = true)
                dialog.show()
            } else {
                params = layoutParams
                applyStyle(frame, style)
                applyGeometry(frame, layoutParams, measureGeometry(frame, availableWindowArea(frame)), remap = true)
                windowManager.addView(frame, layoutParams)
            }
            if (ValueAnimator.areAnimatorsEnabled()) {
                frame.alpha = 0f
                frame.scaleX = 0.98f
                frame.scaleY = 0.98f
                frame.translationY = 4f * frame.resources.displayMetrics.density
                frame.animate().scaleX(1f).scaleY(1f).translationY(0f).alpha(1f)
                    .setDuration(160L).setInterpolator(EntranceMotion.ease).start()
            }
            view.onWindowConfigurationChanged = ::onConfigurationChanged
            val root = view.rootView
            root.viewTreeObserver.addOnPreDrawListener(commitMeasuredSize)
            root.setOnApplyWindowInsetsListener { windowView, insets ->
                onInsetsApplied()
                windowView.onApplyWindowInsets(insets)
            }
            FloatingWindowRuntimeState.attachOverlay(root)
            root.requestApplyInsets()
            onVisibilityChanged(true)
            true
        }.getOrElse {
            hideAfterFailure()
            false
        }
    }

    fun hide(notifyVisibilityChanged: Boolean = true): Boolean {
        val frame = content
        val view = frame?.lyrics
        view?.removeCallbacks(refreshLayout)
        view?.removeCallbacks(refreshDragInsets)
        frame?.animate()?.cancel()
        frame?.removeCallbacks(refreshPreviewStyle)
        stylePreview = null
        stylePreviewPosted = false
        view?.rootView?.viewTreeObserver?.removeOnPreDrawListener(commitMeasuredSize)
        view?.rootView?.let(FloatingWindowRuntimeState::detachOverlay)
        view?.rootView?.setOnApplyWindowInsetsListener(null)
        view?.onWindowConfigurationChanged = null
        gestureActive = false
        dragRelayoutPending = false
        dragInsetsRefreshPosted = false
        layoutRefreshPosted = false
        remapPending = false
        areaRefreshPending = false
        geometry = null
        position = null
        positionUsesLegacyBasis = false
        val removed = runCatching {
            val dialog = overlayDialog
            if (dialog != null) dialog.dismiss()
            else frame?.let(windowManager::removeView)
        }.isSuccess

        overlayDialog = null
        content = null
        params = null
        if (notifyVisibilityChanged) {
            onVisibilityChanged(false)
        }
        return removed
    }

    fun applyStyle(): Boolean {
        val frame = content ?: return true
        val p = params ?: return true
        return runCatching {
            applyStyle(frame)
            updateLayout(frame, p, remap = true)
            true
        }.getOrElse {
            hideAfterFailure()
            false
        }
    }

    internal fun previewStyle(source: Any, transform: ((FloatingLyricsStyle) -> FloatingLyricsStyle)?) {
        val frame = content ?: return
        if (transform == null && stylePreview?.source !== source) return
        stylePreview = transform?.let { StylePreview(source, it) }
        if (!stylePreviewPosted) {
            stylePreviewPosted = true
            frame.postOnAnimation(refreshPreviewStyle)
        }
    }

    private fun updatePreviewStyle() {
        val frame = content ?: return
        val p = params ?: return
        runCatching {
            val preview = stylePreview
            if (preview == null) frame.savedStyle = FloatingLyricsStyleStore.getStyle(context)
            val next = preview?.transform?.invoke(frame.savedStyle) ?: frame.savedStyle
            val previous = frame.style
            if (previous == next) return
            val remeasure = renderStyle(frame, next)
            onPreviewStyleChanged?.invoke(previous, next)
            if (remeasure) updateLayout(frame, p, remap = true)
        }.onFailure {
            Log.w("FloatingLyricsWindow", "Unable to preview overlay style", it)
            hideAfterFailure()
        }
    }

    fun setLocked(locked: Boolean): Boolean {
        val previousLocked = FloatingLyricsStyleStore.isLocked(context)
        FloatingLyricsStyleStore.setLocked(context, locked)
        val updated = updateWindowBehavior()
        if (!updated) FloatingLyricsStyleStore.setLocked(context, previousLocked)
        return updated
    }

    fun setClickThrough(clickThrough: Boolean): Boolean {
        val previousClickThrough = FloatingLyricsStyleStore.isClickThrough(context)
        FloatingLyricsStyleStore.setClickThrough(context, clickThrough)
        val updated = updateWindowBehavior()
        if (!updated) FloatingLyricsStyleStore.setClickThrough(context, previousClickThrough)
        return updated
    }

    private fun handleTouch(view: View, event: MotionEvent): Boolean {
        val p = params ?: return false
        val isLocked = FloatingLyricsStyleStore.isLocked(context)
        val screenEvent = content?.windowTouchEvent ?: event

        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureActive = true
                dragging = false
                dragRelayoutPending = false
                startX = p.x
                startY = p.y
                touchStartX = screenEvent.rawX
                touchStartY = screenEvent.rawY
                true
            }

            MotionEvent.ACTION_MOVE -> {
                if (isLocked || !gestureActive) {
                    true
                } else {
                    if (!dragging && isClick(screenEvent)) return true
                    dragging = true
                    val bounds = geometry ?: return true
                    val dx = (screenEvent.rawX - touchStartX).toInt() *
                        if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1
                    val x = bounds.clampX(startX + dx)
                    val y = bounds.clampY(startY + (screenEvent.rawY - touchStartY).toInt())
                    if (p.x == x && p.y == y) return true
                    p.x = x
                    p.y = y
                    dragRelayoutPending = true
                    runCatching { windowManager.updateViewLayout(view.rootView, p) }
                        .onFailure { hideAfterFailure() }
                        .isSuccess
                }
            }

            MotionEvent.ACTION_UP -> {
                if (!gestureActive) return true
                if (!dragging && isClick(screenEvent)) {
                    val textView = view as? TextView
                    val layout = textView?.layout
                    val text = textView?.text as? android.text.Spanned
                    val x = event.x - (textView?.totalPaddingLeft ?: 0) + (textView?.scrollX ?: 0)
                    val y = event.y - (textView?.totalPaddingTop ?: 0) + (textView?.scrollY ?: 0)
                    val link = if (!isLocked && layout != null && text != null && y >= 0 && y < layout.height) {
                        val line = layout.getLineForVertical(y.toInt())
                        if (x >= layout.getLineLeft(line) && x <= layout.getLineRight(line)) {
                            val offset = layout.getOffsetForHorizontal(line, x)
                            text.getSpans(offset, offset, android.text.style.URLSpan::class.java).firstOrNull()
                        } else null
                    } else null
                    if (link != null && link.url.startsWith("https://")) {
                        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link.url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    } else view.performClick()
                }
                if (!isLocked && dragging) saveDraggedPosition(p)
                gestureActive = false
                if (dragInsetsRefreshPosted) scheduleLayout(refreshArea = true)
                true
            }

            MotionEvent.ACTION_CANCEL -> {
                if (gestureActive) scheduleLayout(remap = true, refreshArea = true)
                gestureActive = false
                true
            }

            else -> true
        }
    }

    private fun isClick(event: MotionEvent): Boolean {
        val threshold = touchSlop.toFloat()
        return abs(event.rawX - touchStartX) <= threshold &&
            abs(event.rawY - touchStartY) <= threshold
    }

    private fun applyStyle(frame: OverlayContent, style: FloatingLyricsStyle = FloatingLyricsStyleStore.getStyle(context)) {
        frame.savedStyle = style
        renderStyle(frame, stylePreview?.transform?.invoke(style) ?: style, force = true)
    }

    private fun renderStyle(frame: OverlayContent, style: FloatingLyricsStyle, force: Boolean = false): Boolean {
        val previous = frame.style.takeUnless { force }
        val previousLayout = frame.layout.takeUnless { force }
        frame.style = style
        val view = frame.lyrics
        val sizeChanged = previous?.textSizeSp != style.textSizeSp
        if (sizeChanged) view.textSize = style.textSizeSp
        val fontChanged = previous?.fontFamily != style.fontFamily ||
            previous.fontWeight != style.fontWeight || previous.customFontId != style.customFontId
        if (fontChanged) {
            FloatingLyricsFontStore.applyTypeface(view, style.fontFamily, style.fontWeight, style.customFontId)
        }
        if (previous?.textColor != style.textColor) view.setTextColor(style.textColor)
        if (previous?.gravity != style.gravity) {
            view.gravity = style.gravity
            view.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
        }
        val textAlpha = Color.alpha(style.textColor)
        if (previous?.shadowRadius != style.shadowRadius ||
            previous.shadowColor != style.shadowColor || Color.alpha(previous.textColor) != textAlpha
        ) {
            if (style.shadowRadius > 0f) {
                view.setShadowLayer(style.shadowRadius, 0f, 0f, AirColorUtils.multiplyAlpha(style.shadowColor, textAlpha))
            } else {
                view.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
        }
        val glowChanged = previous?.glow != style.glow
        if (glowChanged) view.updateLyricsGlow(style.glow)

        val layout = style.layout
        val layoutChanged = previousLayout != layout
        if (layoutChanged) applyWindowLayout(frame, layout)

        val backgroundPlacementChanged =
            previous?.backgroundEnabled != style.backgroundEnabled || previousLayout?.isAxisAligned != layout.isAxisAligned
        if (backgroundPlacementChanged ||
            (style.backgroundEnabled && (previous.backgroundColor != style.backgroundColor ||
                previous.backgroundAlpha != style.backgroundAlpha || previousLayout.cornerRadiusDp != layout.cornerRadiusDp))
        ) {
            applyBackground(frame)
        }
        if (backgroundPlacementChanged || previous.backgroundBlurPercent != style.backgroundBlurPercent ||
            previousLayout.cornerRadiusDp != layout.cornerRadiusDp
        ) {
            applyBackgroundBlur(frame)
        }
        return sizeChanged || fontChanged || glowChanged || layoutChanged
    }

    private fun applyWindowLayout(frame: OverlayContent, layout: FloatingLyricsLayout) {
        frame.layout = layout
        if (frame.rotationDegrees != layout.rotationDegrees) {
            gestureActive = false
            frame.rotationDegrees = layout.rotationDegrees
        }
        val horizontal = dp(layout.paddingHorizontalDp)
        val vertical = dp(layout.paddingVerticalDp)
        frame.lyrics.setPadding(horizontal, vertical, horizontal, vertical)
    }

    private fun applyBackground(frame: OverlayContent) {
        val style = frame.style
        val background = if (style.backgroundEnabled) {
            GradientDrawable().apply {
                cornerRadius = dp(frame.layout.cornerRadiusDp).toFloat()
                setColor(AirColorUtils.withAlpha(style.backgroundColor, style.backgroundAlpha))
            }
        } else null
        val window = overlayDialog?.window
        // System background blur follows the axis-aligned window outline.
        val windowBackground = background?.takeIf { window != null && frame.layout.isAxisAligned }
        frame.lyrics.background = if (windowBackground == null) background else null
        window?.setBackgroundDrawable(windowBackground ?: Color.TRANSPARENT.toDrawable())
    }

    private fun applyBackgroundBlur(frame: OverlayContent) {
        val window = overlayDialog?.window ?: return
        if (Build.VERSION.SDK_INT >= 31) {
            val style = frame.style
            val radius = if (style.backgroundEnabled) {
                (dp(32) * style.backgroundBlurPercent.coerceIn(0, 100) / 100f)
                    .roundToInt().coerceAtMost(150)
            } else 0
            val axisAligned = frame.layout.isAxisAligned
            frame.setObliqueBlur(
                radius = if (axisAligned) 0 else radius,
                cornerRadius = dp(frame.layout.cornerRadiusDp).toFloat()
            )
            window.setBackgroundBlurRadius(if (axisAligned) radius else 0)
        }
    }

    private fun saveDraggedPosition(p: WindowManager.LayoutParams) {
        val bounds = geometry ?: return
        val previous = position ?: return
        saveRelativePosition(
            bounds.position(p.x, p.y, previous),
            usesLegacyBasis = positionUsesLegacyBasis && !bounds.hasVerticalTravel,
        )
    }

    private fun saveRelativePosition(relative: FloatingPosition, usesLegacyBasis: Boolean = false) {
        FloatingLyricsStyleStore.saveRelativePosition(context, relative, usesLegacyBasis)
        position = relative
        positionUsesLegacyBasis = usesLegacyBasis
    }

    private fun updateLayout(remap: Boolean, refreshArea: Boolean) {
        val frame = content ?: return
        val p = params ?: return
        runCatching {
            if (remap) renderStyle(frame, frame.style, force = true)
            updateLayout(frame, p, remap, refreshArea)
        }.onFailure {
            Log.w("FloatingLyricsWindow", "Unable to update overlay geometry", it)
            hideAfterFailure()
        }
    }

    private fun updateLayout(
        frame: OverlayContent,
        p: WindowManager.LayoutParams,
        remap: Boolean,
        refreshArea: Boolean = false,
    ) {
        val previous = geometry
        val area = if (refreshArea || previous == null) availableWindowArea(frame) else previous.area
        val next = if (!remap && previous?.area == area) previous else measureGeometry(frame, area)
        updateGeometry(frame, p, next, remap)
    }

    private fun updateGeometry(
        frame: OverlayContent,
        p: WindowManager.LayoutParams,
        next: FloatingWindowGeometry,
        remap: Boolean,
    ): Boolean {
        if (!applyGeometry(frame, p, next, remap)) return false
        windowManager.updateViewLayout(frame.rootView, p)
        return true
    }

    @Suppress("DEPRECATION")
    private fun availableWindowArea(view: View): FloatingWindowArea {
        windowAreaProvider?.let { return it() }
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windowManager.currentWindowMetrics
            return FloatingWindowArea.fromInsets(
                metrics.bounds.width(), metrics.bounds.height(), metrics.windowInsets
            )
        }
        // Before WindowMetrics, the attached view exposes the display frame fitted by WM.
        // Subtracting rootWindowInsets again would double-count already fitted system bars.
        if (view.isAttachedToWindow) {
            val frame = Rect()
            view.getWindowVisibleDisplayFrame(frame)
            if (!frame.isEmpty) return FloatingWindowArea(frame.width(), frame.height())
        }
        val size = Point()
        windowManager.defaultDisplay.getSize(size)
        return FloatingWindowArea(size.x.coerceAtLeast(1), size.y.coerceAtLeast(1))
    }

    private fun measureGeometry(frame: OverlayContent, area: FloatingWindowArea): FloatingWindowGeometry {
        val width = FloatingWindowGeometry.width(
            area.width, frame.layout.maxWidthPercent
        )
        val view = frame.lyrics
        if (view.maxHeight != area.height) view.maxHeight = area.height
        frame.measureForWindow(width, area.width, area.height)
        return FloatingWindowGeometry(area, frame.preferredWidth, frame.preferredHeight)
    }

    private fun initialPosition(view: View, geometry: FloatingWindowGeometry): FloatingPosition {
        val area = geometry.area
        val (x, y) = FloatingLyricsStyleStore.getPosition(context)
        val initialY = y.coerceIn(0, area.height) + area.legacyTopOffset
        val initial = if (FloatingLyricsStyleStore.hasLegacyPosition(context)) {
            geometry.migrate(x, initialY, touchSlop)
        } else {
            geometry.position(0, initialY, FloatingPosition(0.5f, 0f)).copy(horizontalTravelFraction = 0.5f)
        }
        // Pre-30 must wait for the fitted frame before migrating pixels permanently.
        if (Build.VERSION.SDK_INT >= 30 || view.isAttachedToWindow) saveRelativePosition(initial)
        return initial
    }

    private fun applyGeometry(
        frame: OverlayContent,
        p: WindowManager.LayoutParams,
        next: FloatingWindowGeometry,
        remap: Boolean,
    ): Boolean {
        val view = frame.lyrics
        val area = next.area
        val areaChanged = geometry?.area != area
        if (areaChanged) gestureActive = false

        val saved = position
        val positionBasis = if (frame.rotationDegrees != 0 && (saved == null || positionUsesLegacyBasis)) {
            next.copy(width = view.measuredWidth, height = view.measuredHeight)
        } else next
        val migrated = if (positionUsesLegacyBasis && saved != null) positionBasis.rebaseLegacyPosition(saved) else null
        if (migrated != null && view.isAttachedToWindow) saveRelativePosition(migrated)
        val relative = migrated ?: saved ?: initialPosition(view, positionBasis)
        val (x, y) = if (remap || areaChanged || migrated != null) {
            next.coordinates(relative)
        } else next.clampX(p.x) to next.clampY(p.y)
        val fitChanged = if (Build.VERSION.SDK_INT >= 30 && p.fitInsetsTypes != area.fitInsetsTypes) {
            p.fitInsetsTypes = area.fitInsetsTypes
            true
        } else false
        val changed = fitChanged || p.width != next.width || p.height != next.height || p.x != x || p.y != y
        p.width = next.width
        p.height = next.height
        p.x = x
        p.y = y
        geometry = next
        return changed
    }

    private fun updateWindowBehavior(): Boolean {
        val view = lyricsView ?: return true
        val p = params ?: return true
        return runCatching {
            p.flags = windowFlagsForCurrentBehavior()
            windowManager.updateViewLayout(view.rootView, p)
            true
        }.getOrElse {
            hideAfterFailure()
            false
        }
    }

    private fun hideAfterFailure() {
        hide(notifyVisibilityChanged = true)
    }

    private fun windowFlagsForCurrentBehavior(): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (Build.VERSION.SDK_INT >= 31) {
            flags = flags or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        }
        return if (FloatingLyricsStyleStore.isClickThrough(context)) {
            flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            flags
        }
    }

    private fun dp(value: Int): Int {
        return (value * windowContext.resources.displayMetrics.density).toInt()
    }

    private class OverlayContent(
        val lyrics: FloatingLyricsTextView,
        var savedStyle: FloatingLyricsStyle,
    ) : RotatingContentLayout(lyrics) {
        var style = savedStyle
        var layout = style.layout

        private val origin = IntArray(2)
        private val outline = Path()
        private val clip = Region()
        private val touchRegion = Region()
        private val appliedTouchRegion = Region()
        private var obliqueBlur: FloatingBubbleBlurView? = null

        var windowTouchEvent: MotionEvent? = null
            private set

        fun setObliqueBlur(radius: Int, cornerRadius: Float) {
            // SurfaceView blur regions became available in Android 17 QPR2.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
                Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.CINNAMON_BUN + 2
            ) return
            if (radius == 0) {
                obliqueBlur?.let { removeView(it) }
                obliqueBlur = null
                return
            }
            val blur = obliqueBlur ?: FloatingBubbleBlurView(context).also {
                obliqueBlur = it
                addView(it, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
            blur.setEffect(radius, cornerRadius)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            obliqueBlur?.measure(
                MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
            )
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
                obliqueBlur?.let { blur ->
                    blur.layout(0, 0, width, height)
                    blur.updateRegion(lyrics)
                }
            }
            if (Build.VERSION.SDK_INT < 33) return
            val surface = rootSurfaceControl ?: return
            if (layout.isAxisAligned) {
                if (!appliedTouchRegion.isEmpty) {
                    surface.setTouchableRegion(null)
                    appliedTouchRegion.setEmpty()
                }
                return
            }

            getLocationInWindow(origin)
            outline.rewind()
            outline.addRect(0f, 0f, lyrics.width.toFloat(), lyrics.height.toFloat(), Path.Direction.CW)
            outline.transform(lyrics.matrix)
            outline.offset((origin[0] + lyrics.left).toFloat(), (origin[1] + lyrics.top).toFloat())
            clip.set(origin[0], origin[1], origin[0] + width, origin[1] + height)
            touchRegion.setPath(outline, clip)
            // Setting a touch region schedules another layout pass.
            if (touchRegion != appliedTouchRegion) {
                surface.setTouchableRegion(touchRegion)
                appliedTouchRegion.set(touchRegion)
            }
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // Some Android versions derive raw coordinates from the event's child transform.
            windowTouchEvent = event
            return try {
                super.dispatchTouchEvent(event)
            } finally {
                windowTouchEvent = null
            }
        }
    }

    private companion object {
        const val DRAG_INSETS_REFRESH_DELAY_MS = 80L
    }
}
