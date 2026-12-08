package com.andsi.airlyrics.floating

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
import android.view.WindowManager
import android.widget.TextView
import androidx.core.graphics.drawable.toDrawable
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.color.AirColorUtils
import com.andsi.airlyrics.core.model.FloatingPosition
import com.andsi.airlyrics.design.RotatingContentLayout
import com.andsi.airlyrics.settings.store.FloatingLyricsFontStore
import com.andsi.airlyrics.settings.store.FloatingLyricsStyleStore
import kotlin.math.abs
import kotlin.math.roundToInt

class FloatingLyricsWindow internal constructor(
    private val context: Context,
    private val windowAreaProvider: (() -> FloatingWindowArea)?,
    private val onVisibilityChanged: (Boolean) -> Unit,
) {
    constructor(context: Context, onVisibilityChanged: (Boolean) -> Unit) :
        this(context, null, onVisibilityChanged)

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
    private var remeasurePending = false
    private var dragRelayoutPending = false
    private var dragInsetsRefreshPosted = false
    private val refreshLayout = Runnable {
        val remap = remapPending
        val refreshArea = areaRefreshPending
        val remeasure = remeasurePending
        layoutRefreshPosted = false
        remapPending = false
        areaRefreshPending = false
        remeasurePending = false
        updateLayout(remap, refreshArea, remeasure)
    }
    private val refreshDragInsets = Runnable {
        dragInsetsRefreshPosted = false
        scheduleLayout(refreshArea = true)
    }
    private val layoutListener = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
            scheduleLayout(refreshArea = Build.VERSION.SDK_INT < 30, remeasure = true)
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

    private fun scheduleLayout(
        remap: Boolean = false,
        refreshArea: Boolean = false,
        remeasure: Boolean = false,
    ) {
        val view = lyricsView ?: return
        remapPending = remapPending || remap
        areaRefreshPending = areaRefreshPending || refreshArea
        remeasurePending = remeasurePending || remeasure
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

        val frame = OverlayContent(view)
        view.setOnTouchListener(::handleTouch)

        return runCatching {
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
                applyStyle(frame)
                window.decorView.setPadding(0, 0, 0, 0)
                calculateLayout(frame, attributes, remap = true)
                dialog.show()
            } else {
                params = layoutParams
                applyStyle(frame)
                calculateLayout(frame, layoutParams, remap = true)
                windowManager.addView(frame, layoutParams)
            }
            view.onWindowConfigurationChanged = ::onConfigurationChanged
            view.addOnLayoutChangeListener(layoutListener)
            val root = view.rootView
            root.setOnApplyWindowInsetsListener { windowView, insets ->
                onInsetsApplied()
                windowView.onApplyWindowInsets(insets)
            }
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
        view?.removeOnLayoutChangeListener(layoutListener)
        view?.rootView?.setOnApplyWindowInsetsListener(null)
        view?.onWindowConfigurationChanged = null
        gestureActive = false
        dragRelayoutPending = false
        dragInsetsRefreshPosted = false
        layoutRefreshPosted = false
        remapPending = false
        areaRefreshPending = false
        remeasurePending = false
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
            if (calculateLayout(frame, p, remap = true)) windowManager.updateViewLayout(frame.rootView, p)
            true
        }.getOrElse {
            hideAfterFailure()
            false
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

    private fun applyStyle(frame: OverlayContent) {
        val style = FloatingLyricsStyleStore.getStyle(context)
        val view = frame.lyrics
        if (frame.rotationDegrees != style.rotationDegrees) {
            gestureActive = false
            frame.rotationDegrees = style.rotationDegrees
        }

        view.textSize = style.textSizeSp
        FloatingLyricsFontStore.applyTypeface(
            view,
            style.fontFamily,
            style.fontWeight,
            style.customFontId
        )
        view.setTextColor(style.textColor)
        view.gravity = style.gravity
        view.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
        view.setPadding(
            dp(style.paddingHorizontalDp),
            dp(style.paddingVerticalDp),
            dp(style.paddingHorizontalDp),
            dp(style.paddingVerticalDp)
        )

        if (style.shadowRadius > 0f) {
            view.setShadowLayer(
                style.shadowRadius,
                0f,
                0f,
                AirColorUtils.multiplyAlpha(style.shadowColor, Color.alpha(style.textColor))
            )
        } else {
            view.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }

        val background = if (style.backgroundEnabled) {
            GradientDrawable().apply {
                cornerRadius = dp(style.cornerRadiusDp).toFloat()
                setColor(AirColorUtils.withAlpha(style.backgroundColor, style.backgroundAlpha))
            }
        } else null
        val window = overlayDialog?.window
        // System background blur follows the axis-aligned window outline.
        val windowBackground = background?.takeIf { window != null && style.rotationDegrees % 90 == 0 }
        view.background = if (windowBackground == null) background else null
        window?.setBackgroundDrawable(windowBackground ?: Color.TRANSPARENT.toDrawable())
        if (window != null && Build.VERSION.SDK_INT >= 31) {
            val radius = if (windowBackground != null) {
                (dp(32) * style.backgroundBlurPercent.coerceIn(0, 100) / 100f)
                    .roundToInt().coerceAtMost(150)
            } else 0
            window.setBackgroundBlurRadius(radius)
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

    private fun updateLayout(remap: Boolean, refreshArea: Boolean, remeasure: Boolean) {
        val frame = content ?: return
        val p = params ?: return
        runCatching {
            if (remap) applyStyle(frame)
            if (calculateLayout(frame, p, remap, refreshArea, remeasure || remap)) {
                windowManager.updateViewLayout(frame.rootView, p)
            }
        }.onFailure {
            Log.w("FloatingLyricsWindow", "Unable to update overlay geometry", it)
            hideAfterFailure()
        }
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
            area.width, FloatingLyricsStyleStore.getStyle(context).maxWidthPercent
        )
        val view = frame.lyrics
        if (view.maxHeight != area.height) view.maxHeight = area.height
        frame.measureForWindow(width, area.width, area.height)
        return FloatingWindowGeometry(area, frame.measuredWidth, frame.measuredHeight)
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

    private fun calculateLayout(
        frame: OverlayContent,
        p: WindowManager.LayoutParams,
        remap: Boolean,
        refreshArea: Boolean = false,
        remeasure: Boolean = true,
    ): Boolean {
        val view = frame.lyrics
        val previous = geometry
        val area = if (refreshArea || previous == null) availableWindowArea(frame) else previous.area
        val areaChanged = previous?.area != area
        val previousContentWidth = view.measuredWidth
        val next = if (remeasure || areaChanged) measureGeometry(frame, area) else previous
        if (areaChanged) gestureActive = false

        val saved = position
        val positionBasis = if (frame.rotationDegrees != 0 && (saved == null || positionUsesLegacyBasis)) {
            next.copy(width = view.measuredWidth, height = view.measuredHeight)
        } else next
        val migrated = if (positionUsesLegacyBasis && saved != null) positionBasis.rebaseLegacyPosition(saved) else null
        if (migrated != null && view.isAttachedToWindow) saveRelativePosition(migrated)
        val relative = migrated ?: saved ?: initialPosition(view, positionBasis)
        val (x, y) = if (remap || areaChanged || previousContentWidth != view.measuredWidth || migrated != null) {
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

    private class OverlayContent(val lyrics: FloatingLyricsTextView) : RotatingContentLayout(lyrics) {
        private val origin = IntArray(2)
        private val outline = Path()
        private val clip = Region()
        private val touchRegion = Region()
        private val appliedTouchRegion = Region()

        var windowTouchEvent: MotionEvent? = null
            private set

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            if (Build.VERSION.SDK_INT < 33) return
            val surface = rootSurfaceControl ?: return
            if (rotationDegrees % 90 == 0) {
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
