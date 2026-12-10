package com.andsi.airlyrics.core.model

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.URLSpan

/** Link targets are supplied by the provider, never by editable lyric content. */
fun LyricsAttribution.displayText(): CharSequence = SpannableStringBuilder(provider).apply {
    linkText(0, providerUrl)
    credits.forEach { credit ->
        append(" · ")
        val start = length
        append(credit.name)
        linkText(start, credit.url)
    }
}

private fun SpannableStringBuilder.linkText(start: Int, url: String?) {
    if (start < length && url?.startsWith("https://") == true) {
        setSpan(URLSpan(url), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}
