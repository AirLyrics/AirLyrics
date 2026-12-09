package com.andsi.airlyrics.floating

import androidx.annotation.MainThread
import com.andsi.airlyrics.core.model.FloatingLyricsStyle

internal object FloatingStylePreview {
    private var observer: ((Any, ((FloatingLyricsStyle) -> FloatingLyricsStyle)?) -> Unit)? = null

    @MainThread
    fun observe(listener: (Any, ((FloatingLyricsStyle) -> FloatingLyricsStyle)?) -> Unit): AutoCloseable {
        observer = listener
        return AutoCloseable { if (observer === listener) observer = null }
    }

    @MainThread
    fun update(source: Any, transform: ((FloatingLyricsStyle) -> FloatingLyricsStyle)?) {
        observer?.invoke(source, transform)
    }
}
