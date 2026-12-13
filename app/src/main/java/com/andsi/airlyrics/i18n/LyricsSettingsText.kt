package com.andsi.airlyrics.i18n

import android.content.Context
import android.icu.text.ListFormatter
import androidx.annotation.StringRes
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.core.model.WordByWordAnimationMode

internal fun Context.localizedLyricsSourceTitle(
    lyricsSearchSource: LyricsSearchSource
): String = getString(lyricsSourceTitleRes(lyricsSearchSource))

internal fun Context.localizedLyricsSourceCompactTitle(
    lyricsSearchSource: LyricsSearchSource
): String = getString(lyricsSourceCompactTitleRes(lyricsSearchSource))

internal fun Context.localizedLyricsSourceList(
    lyricsSearchSources: List<LyricsSearchSource>
): String {
    val sourceTitles = lyricsSearchSources.distinct().map(::localizedLyricsSourceTitle)
    return if (sourceTitles.isEmpty()) {
        getString(R.string.ui_off)
    } else {
        ListFormatter.getInstance(resources.configuration.locales[0]).format(sourceTitles)
    }
}

@StringRes
internal fun lyricsSourceTitleRes(lyricsSearchSource: LyricsSearchSource): Int =
    when (lyricsSearchSource) {
        LyricsSearchSource.LOCAL_ONLY -> R.string.ui_local_only
        LyricsSearchSource.NETEASE -> R.string.ui_netease_cloud_music
        LyricsSearchSource.MUSIXMATCH -> R.string.provider_musixmatch
        LyricsSearchSource.LRCLIB -> R.string.provider_lrclib
        LyricsSearchSource.SPICY -> if (!com.andsi.airlyrics.core.model.LyricsSourceCapability.spicyConfigured(com.andsi.airlyrics.BuildConfig.SPICY_CLIENT_KEY)) R.string.provider_spicy_unavailable else R.string.provider_spicy
        LyricsSearchSource.APPLE -> R.string.provider_apple
        LyricsSearchSource.UNISON -> R.string.provider_unison
    }

@StringRes
internal fun lyricsSourceCompactTitleRes(lyricsSearchSource: LyricsSearchSource): Int =
    when (lyricsSearchSource) {
        LyricsSearchSource.LOCAL_ONLY -> R.string.ui_local_only
        LyricsSearchSource.NETEASE -> R.string.provider_netease_compact
        LyricsSearchSource.MUSIXMATCH -> R.string.provider_musixmatch_compact
        LyricsSearchSource.LRCLIB -> R.string.provider_lrclib
        LyricsSearchSource.SPICY -> R.string.provider_spicy
        LyricsSearchSource.APPLE -> R.string.provider_apple
        LyricsSearchSource.UNISON -> R.string.provider_unison
    }

internal fun Context.localizedLyricsContentModeTitle(mode: LyricsContentDisplayMode): String =
    getString(lyricsContentModeTitleRes(mode))

@StringRes
internal fun lyricsContentModeTitleRes(mode: LyricsContentDisplayMode): Int = when (mode) {
    LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION -> R.string.ui_original_translation
    LyricsContentDisplayMode.TRANSLATION_WITH_ORIGINAL -> R.string.ui_translation_original
    LyricsContentDisplayMode.ORIGINAL_ONLY -> R.string.ui_original_only
    LyricsContentDisplayMode.TRANSLATION_ONLY -> R.string.ui_translation_only
}

internal fun Context.localizedScriptPreferenceTitle(preference: LyricsScriptPreference): String =
    getString(scriptPreferenceTitleRes(preference))

@StringRes
internal fun scriptPreferenceTitleRes(preference: LyricsScriptPreference): Int = when (preference) {
    LyricsScriptPreference.SIMPLIFIED -> R.string.ui_script_simplified
    LyricsScriptPreference.TRADITIONAL -> R.string.ui_script_traditional
    LyricsScriptPreference.NONE -> R.string.ui_script_none
}

internal fun Context.localizedLyricsLineModeTitle(mode: LyricsLineDisplayMode): String =
    getString(lyricsLineModeTitleRes(mode))

@StringRes
internal fun lyricsLineModeTitleRes(mode: LyricsLineDisplayMode): Int = when (mode) {
    LyricsLineDisplayMode.CURRENT_ONLY -> R.string.ui_current_line
    LyricsLineDisplayMode.PREVIOUS_AND_CURRENT -> R.string.ui_previous_current
    LyricsLineDisplayMode.CURRENT_AND_NEXT -> R.string.ui_current_next
    LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT -> R.string.ui_prev_current_next
}

internal fun Context.localizedLyricsSwitchAnimationTitle(mode: LyricsSwitchAnimationMode): String =
    getString(lyricsSwitchAnimationTitleRes(mode))

@StringRes
internal fun lyricsSwitchAnimationTitleRes(mode: LyricsSwitchAnimationMode): Int = when (mode) {
    LyricsSwitchAnimationMode.NONE -> R.string.ui_off
    LyricsSwitchAnimationMode.FADE -> R.string.ui_soft_fade
    LyricsSwitchAnimationMode.SPICY -> R.string.ui_animation_spicy
}

internal fun Context.localizedWordByWordAnimationTitle(mode: WordByWordAnimationMode): String {
    val titleRes = when (mode) {
        WordByWordAnimationMode.CLASSIC -> R.string.ui_animation_classic
        WordByWordAnimationMode.SPICY -> R.string.ui_animation_spicy
        WordByWordAnimationMode.SCALE_POP_IN -> R.string.ui_animation_scale_pop_in
        WordByWordAnimationMode.SIX_SEVEN -> R.string.ui_animation_six_seven
    }
    return getString(titleRes)
}
