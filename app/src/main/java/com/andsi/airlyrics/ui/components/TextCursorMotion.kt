package com.andsi.airlyrics.ui.components

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.os.Build
import android.os.SystemClock
import android.text.Editable
import android.text.Selection
import android.text.TextUtils
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import androidx.annotation.AttrRes
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.graphics.withTranslation
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.google.android.material.textfield.TextInputEditText
import kotlin.math.abs

internal open class CaretEditText @JvmOverloads constructor(
    context: Context,
    @AttrRes defStyleAttr: Int = androidx.appcompat.R.attr.editTextStyle,
) : AppCompatEditText(context, null, defStyleAttr) {
    private val caret = installTextCursorMotion()

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? =
        super.onCreateInputConnection(outAttrs)?.let { caret?.observeImeMoves(it) ?: it }
}

internal class CaretTextInputEditText(context: Context) : TextInputEditText(context) {
    private val caret = installTextCursorMotion()

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? =
        super.onCreateInputConnection(outAttrs)?.let { caret?.observeImeMoves(it) ?: it }
}

private fun EditText.installTextCursorMotion(): SlidingTextCursor? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    val drawable = textCursorDrawable ?: return null
    val caret = SlidingTextCursor(this, drawable.mutate())
    textCursorDrawable = caret
    caret.bind()
    return caret
}

private class SlidingTextCursor(
    private val input: EditText,
    cursor: Drawable,
) : DrawableWrapper(cursor), View.OnAttachStateChangeListener, TextWatcher {
    private data class Edit(val buffer: Editable, val commonPrefix: String)
    private data class Move(val offset: Int?, val time: Long)

    private val accessibility = input.context.getSystemService(AccessibilityManager::class.java)
    private val touchSlop = ViewConfiguration.get(input.context).scaledTouchSlop
    private val previousBounds = Rect()
    private val windowPosition = IntArray(2)
    private var windowX = 0
    private var windowY = 0
    private var scrollX = 0
    private var scrollY = 0
    private var width = 0
    private var height = 0
    private var lastDrawnX = Float.NaN
    private var animationStartX = 0f
    private var animator: ValueAnimator? = null
    private var edit: Edit? = null
    private var pendingMove: Move? = null
    private var tapCandidate = false
    private var downX = 0f
    private var downY = 0f
    private var observer: ViewTreeObserver? = null
    private val focusListener = ViewTreeObserver.OnGlobalFocusChangeListener { previous, _ ->
        if (previous === input) reset()
    }
    private val windowFocusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
        if (!focused) reset()
    }

    @SuppressLint("ClickableViewAccessibility")
    fun bind() {
        input.addTextChangedListener(this)
        // Observe taps without consuming them so EditText still dispatches clicks and accessibility actions.
        input.setOnTouchListener { _, event ->
            trackTouch(event)
            false
        }
        input.setOnKeyListener { _, _, event ->
            trackNavigationKey(event)
            false
        }
        input.addOnAttachStateChangeListener(this)
        if (input.isAttachedToWindow) onViewAttachedToWindow(input)
    }

    fun observeImeMoves(connection: InputConnection): InputConnection =
        object : InputConnectionWrapper(connection, false) {
            override fun setSelection(start: Int, end: Int): Boolean {
                val previousOffset = input.selectionEnd
                val wasEligibleForMotion = canAnimate()
                if (!super.setSelection(start, end)) return false
                if ((input.selectionStart != start) || (input.selectionEnd != end)) return true

                if (!wasEligibleForMotion || (start != end)) {
                    pendingMove = null
                } else if (start != previousOffset) {
                    queueMove(start)
                }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                val handled = super.sendKeyEvent(event)
                if (handled) trackNavigationKey(event)
                return handled
            }
        }

    override fun onViewAttachedToWindow(view: View) {
        observer = view.viewTreeObserver.also {
            it.addOnGlobalFocusChangeListener(focusListener)
            it.addOnWindowFocusChangeListener(windowFocusListener)
        }
    }

    override fun onViewDetachedFromWindow(view: View) {
        observer?.takeIf { it.isAlive }?.apply {
            removeOnGlobalFocusChangeListener(focusListener)
            removeOnWindowFocusChangeListener(windowFocusListener)
        }
        observer = null
        reset()
    }

    override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) {
        pendingMove = null
        edit = null
        val buffer = (text as? Editable) ?: return
        val offset = Selection.getSelectionEnd(buffer)
        val prefixLength = minOf(count, after)
        if ((offset < 0) || (offset != (start + count)) || (offset != Selection.getSelectionStart(buffer)) ||
            (count == after) || (abs(count - after) > MAX_INCREMENTAL_EDIT_LENGTH) ||
            (prefixLength > MAX_COMPOSING_PREFIX_LENGTH) || !canAnimate()
        ) return

        val prefix = if (prefixLength == 0) "" else TextUtils.substring(buffer, start, start + prefixLength)
        edit = Edit(buffer, prefix)
    }

    override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {
        val (buffer, commonPrefix) = edit ?: return
        edit = null
        if ((text === buffer) && text.regionMatches(start, commonPrefix, 0, commonPrefix.length)) {
            queueMove(start + count)
        }
    }

    override fun afterTextChanged(text: Editable?) = Unit

    override fun draw(canvas: Canvas) {
        if (!canAnimate()) {
            reset()
            super.draw(canvas)
            return
        }

        val target = bounds
        val sameViewport = updateViewport()
        val allowMove = pendingMove?.let { (offset, time) ->
            val age = SystemClock.uptimeMillis() - time
            (age <= MAX_MOVE_AGE_MS) &&
                ((offset == null) || (offset == input.selectionEnd))
        } == true
        pendingMove = null

        if (!sameViewport || (previousBounds.top != target.top) || (previousBounds.bottom != target.bottom)) {
            animator?.cancel()
        } else if (previousBounds.left != target.left) {
            animator?.cancel()
            if (allowMove && lastDrawnX.isFinite() && (lastDrawnX != target.left.toFloat())) {
                animationStartX = lastDrawnX
                startAnimation()
            }
        }
        previousBounds.set(target)

        val running = animator?.takeIf { it.isStarted }
        lastDrawnX = if (running == null) target.left.toFloat() else {
            animationStartX + ((target.left - animationStartX) * running.animatedFraction)
        }
        val translation = lastDrawnX - target.left
        if (translation == 0f) {
            super.draw(canvas)
        } else {
            canvas.withTranslation(translation, 0f) { super.draw(this) }
        }
    }

    private fun updateViewport(): Boolean {
        input.getLocationInWindow(windowPosition)
        val unchanged = (windowX == windowPosition[0]) && (windowY == windowPosition[1]) &&
            (scrollX == input.scrollX) && (scrollY == input.scrollY) &&
            (width == input.width) && (height == input.height)
        windowX = windowPosition[0]
        windowY = windowPosition[1]
        scrollX = input.scrollX
        scrollY = input.scrollY
        width = input.width
        height = input.height
        return unchanged
    }

    private fun canAnimate(): Boolean =
        input.isAttachedToWindow && input.isLaidOut && input.isFocused && input.hasWindowFocus() &&
            input.isEnabled && input.isShown && input.isCursorVisible &&
            (input.selectionStart >= 0) && (input.selectionStart == input.selectionEnd) &&
            ValueAnimator.areAnimatorsEnabled() && (accessibility?.isTouchExplorationEnabled != true)

    private fun trackNavigationKey(event: KeyEvent) {
        if ((event.action != KeyEvent.ACTION_DOWN) || !event.hasNoModifiers()) return
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MOVE_HOME,
            KeyEvent.KEYCODE_MOVE_END,
            -> if (canAnimate()) queueMove()
        }
    }

    private fun trackTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tapCandidate = canAnimate()
                downX = event.x
                downY = event.y
            }
            MotionEvent.ACTION_MOVE -> if (!isNearTouchStart(event)) {
                tapCandidate = false
            }
            MotionEvent.ACTION_UP -> {
                val heldFor = event.eventTime - event.downTime
                if (tapCandidate && isNearTouchStart(event) && (heldFor < ViewConfiguration.getLongPressTimeout())) {
                    queueMove()
                }
                tapCandidate = false
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tapCandidate = false
        }
    }

    private fun isNearTouchStart(event: MotionEvent): Boolean =
        (abs(event.x - downX) <= touchSlop) && (abs(event.y - downY) <= touchSlop)

    private fun queueMove(offset: Int? = null) {
        pendingMove = Move(offset, SystemClock.uptimeMillis())
    }

    private fun startAnimation() {
        val motion = animator ?: ValueAnimator.ofFloat(0f, 1f).apply {
            duration = AirUiTokens.Motion.TextCursorSlideMs
            interpolator = CURSOR_INTERPOLATOR
            addUpdateListener {
                if (!canAnimate()) reset()
                input.postInvalidateOnAnimation()
            }
        }.also { animator = it }
        motion.start()
    }

    private fun reset() {
        animator?.cancel()
        previousBounds.setEmpty()
        lastDrawnX = Float.NaN
        pendingMove = null
        tapCandidate = false
        edit = null
    }

    private companion object {
        const val MAX_INCREMENTAL_EDIT_LENGTH = 32
        const val MAX_COMPOSING_PREFIX_LENGTH = 256
        const val MAX_MOVE_AGE_MS = AirUiTokens.Motion.TextCursorSlideMs * 2
        val CURSOR_INTERPOLATOR = DecelerateInterpolator()
    }
}
