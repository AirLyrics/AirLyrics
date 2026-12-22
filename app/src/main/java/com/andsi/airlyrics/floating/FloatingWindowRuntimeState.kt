package com.andsi.airlyrics.floating

import android.view.View
import java.lang.ref.WeakReference

internal object FloatingWindowRuntimeState {
    private var overlay = WeakReference<View>(null)
    private var focusedEditor: Any? = null

    fun attachOverlay(root: View) {
        overlay = WeakReference(root)
        root.visibility = if (focusedEditor == null) View.VISIBLE else View.INVISIBLE
    }

    fun detachOverlay(root: View) {
        if (overlay.get() === root) overlay.clear()
    }

    fun setEditorFocused(token: Any, focused: Boolean) {
        if (!focused && focusedEditor !== token) return
        focusedEditor = if (focused) token else null
        overlay.get()?.visibility = if (focused) View.INVISIBLE else View.VISIBLE
    }

    @Volatile
    private var latestState: FloatingWindowStateBroadcast.State? = null

    fun update(state: FloatingWindowStateBroadcast.State) {
        latestState = state
    }

    fun snapshot(): FloatingWindowStateBroadcast.State? = latestState
}
