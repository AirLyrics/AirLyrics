package com.andsi.airlyrics.ui.model

import android.graphics.Canvas
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.andsi.airlyrics.core.model.FloatingLyricsPreset
import com.andsi.airlyrics.core.model.FloatingLyricsStyle
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsInterludeSettings
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.ui.components.SettingsUndoAction
import com.andsi.airlyrics.ui.pages.floating.FontPanelOperations
import kotlinx.coroutines.flow.Flow

internal data class FloatingFocusBubbleHandle(
    val view: LinearLayout,
    val titleView: TextView,
    val closeButton: View,
    val drawContents: (Canvas) -> Unit,
    val rebuildContent: () -> Unit,
    val updateActions: (Boolean, SettingsUndoAction?) -> Unit,
    val animateUndo: () -> Unit,
    val finishUndoAnimation: () -> Unit,
    val updateNavigation: (String?, (() -> Unit)?) -> Unit = { _, _ -> },
    val updateHeaderAction: (View?, Boolean) -> Unit = { _, _ -> },
)

internal data class FloatingPreviewHighlightProgress(
    val completedEnd: Int,
    val activeStart: Int,
    val activeEnd: Int,
    val activeFraction: Float,
    val hasActiveCharacter: Boolean,
)

internal interface FloatingPreviewPlayback {
    val view: TextView
    val showingInterlude: Boolean
    val loopsWithInterlude: Boolean
    fun updateLyrics(text: CharSequence)
    fun syncVisibility(visible: Boolean, interludeEnabled: Boolean, collapsing: Boolean)
}

internal interface FloatingUiHost {
    fun settingGrid(vararg items: FloatingSettingTile): LinearLayout
    fun floatingTile(item: FloatingSettingTile): View
    fun floatingFocusBubble(
        title: String,
        subtitle: String,
        onReset: (() -> Unit)?,
        onClose: () -> Unit,
        onUndo: (() -> Unit)? = null,
        onInteraction: (() -> Unit)? = null,
        content: LinearLayout.() -> Unit,
    ): FloatingFocusBubbleHandle

    fun floatingStyle(): FloatingLyricsStyle
    fun floatingStyleDefaults(preset: String): FloatingLyricsStyle
    fun floatingPresets(): List<FloatingLyricsPreset>
    fun saveFloatingPreset(): FloatingLyricsPreset.Saved
    fun removeFloatingPreset(preset: FloatingLyricsPreset.Saved)
    val floatingFontOperations: FontPanelOperations
    fun floatingCustomFontName(): String?
    fun selectFloatingFontFile()
    val floatingColorSwatchChanges: Flow<Long>
    fun floatingColorSwatches(): List<Int>
    fun saveFloatingColorSwatch(color: Int): Boolean
    fun removeFloatingColorSwatch(color: Int): Boolean
    fun isFloatingPreviewExpanded(): Boolean
    fun setFloatingPreviewExpanded(expanded: Boolean)
    fun floatingDisplaySummary(): String
    fun autoHideWhenPausedEnabled(): Boolean
    fun autoHideWhenLyricsUnavailableEnabled(): Boolean
    fun displayScopeSupported(): Boolean
    fun displayScopeEnabled(): Boolean
    fun displayScopeSelectedCount(): Int
    fun displayScopeSummary(): String
    fun hasUsageStatsAccess(): Boolean
    fun createFloatingPreviewPlayback(
        text: CharSequence,
        style: FloatingLyricsStyle,
        onPlaybackChanged: () -> Unit,
    ): FloatingPreviewPlayback
    fun hasAnimatedFloatingPreviewHighlight(view: TextView): Boolean
    fun animateFloatingPreviewText(view: TextView, durationMs: Long)
    fun classicPreviewProgressForLine(lineText: String): (Long) -> FloatingPreviewHighlightProgress
    fun applyAnimatedFloatingPreviewHighlight(
        text: android.text.SpannableStringBuilder,
        currentLine: String,
        start: Int,
        color: Int,
        mode: WordByWordAnimationMode,
    )
    fun applyAnimatedFloatingPreviewLine(
        text: android.text.SpannableStringBuilder,
        start: Int, end: Int, lineOffset: Int, partIndex: Int, color: Int, animated: Boolean = true,
    )
    fun updateFloatingPreviewPlayback(view: TextView, positionMs: Long)
    fun TextView.applyFloatingPreviewStyle(style: FloatingLyricsStyle)
    fun applyFloatingPreset(preset: String)
    fun applyFloatingStyle(style: FloatingLyricsStyle)
    fun previewFloatingStyle(source: Any, transform: ((FloatingLyricsStyle) -> FloatingLyricsStyle)?)
    fun applyFloatingTextSize(textSizeSp: Float, refreshPage: Boolean = true)
    fun applyFloatingTextColor(color: Int, refreshPage: Boolean = true)
    fun applyFloatingTextAlpha(alpha: Int, refreshPage: Boolean = true)
    fun applyFloatingBackgroundColor(color: Int, refreshPage: Boolean = true)
    fun applyFloatingBackgroundEnabled(enabled: Boolean)
    fun applyFloatingBackgroundAlpha(alpha: Int)
    fun applyFloatingBackgroundBlurPercent(percent: Int)
    fun applyFloatingGravity(gravity: Int)
    fun applyFloatingShadowRadius(radius: Float)
    fun applyFloatingShadowColor(color: Int)
    fun applyFloatingMaxWidthPercent(percent: Int)
    fun applyFloatingPaddingHorizontal(paddingDp: Int)
    fun applyFloatingPaddingVertical(paddingDp: Int)
    fun applyFloatingCornerRadius(radiusDp: Int)
    fun applyFloatingWordByWordHighlightColor(color: Int)
    fun lyricsContentDisplayMode(): LyricsContentDisplayMode
    fun lyricsScriptPreference(): LyricsScriptPreference
    fun lyricsLineDisplayMode(): LyricsLineDisplayMode
    fun lyricsSwitchAnimationMode(): LyricsSwitchAnimationMode
    fun lyricsInterludeSettings(): LyricsInterludeSettings
    fun setInterludeAnimationEnabled(enabled: Boolean)
    fun setInterludeMinimumIntervalSeconds(seconds: Int)
    fun wordByWordAnimationMode(): WordByWordAnimationMode
    fun setWordByWordAnimationMode(mode: WordByWordAnimationMode)
    fun hideUnsungWords(): Boolean
    fun setHideUnsungWords(enabled: Boolean)
    fun wordByWordLyricsEnabled(): Boolean
    fun setLyricsContentDisplayMode(mode: LyricsContentDisplayMode)
    fun setLyricsScriptPreference(preference: LyricsScriptPreference)
    fun setLyricsLineDisplayMode(mode: LyricsLineDisplayMode)
    fun setLyricsSwitchAnimationMode(mode: LyricsSwitchAnimationMode)
    fun setWordByWordLyricsEnabled(enabled: Boolean)
    fun notifyFloatingStyleChanged()
    fun notifyFloatingTextChanged()
}
