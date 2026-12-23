package com.andsi.airlyrics.ui.model

import android.graphics.Bitmap
import android.media.session.MediaController
import android.net.Uri
import com.andsi.airlyrics.core.model.LyricsSearchOptions
import com.andsi.airlyrics.core.model.LyricsSearchSource

internal data class MediaPageState(
    val controllers: List<MediaController>,
    val selectedPackage: String?,
    val selectedController: MediaController?,
    val selectedTitle: String?,
    val selectedArtist: String?,
    val selectedArtworkBitmap: Bitmap?,
    val selectedArtworkUri: Uri?,
)

internal data class CurrentMediaUiInfo(
    val displayText: String,
    val isEmpty: Boolean = false,
)

internal enum class LyricsDeleteMode { PLAIN, WORD_BY_WORD, ALL }

internal enum class LocalLyricsUiChange { SAVED, DELETED }

internal data class CurrentLyricsUiState(
    val media: CurrentMediaUiInfo?,
    val localSourceText: String?,
    val plainLyricsTitle: String?,
    val canRemoveAllLyrics: Boolean,
    val hasLocalWordByWordLyrics: Boolean,
    val wordByWordLyricsEnabled: Boolean,
    val offsetMs: Long,
    val operationTarget: LyricsOperationTarget? = null,
    val canRemovePlainLyrics: Boolean = false,
    val canRemoveWordByWordLyrics: Boolean = false,
    val usesPlayerOffset: Boolean = false,
)

internal data class LocalLyricsUiItem(
    val name: String,
    val modifiedTimeMillis: Long,
    val sizeBytes: Long,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val indexKey: String = "",
    val provenance: String = "",
    val providerId: String = "local",
    val hasLyricsText: Boolean = true,
    val hasWordByWordLyrics: Boolean = false,
    val canDelete: Boolean = false,
    val displayTitle: String,
    val subtitle: String = "",
    val typeText: String = "",
    val metaText: String = "",
    val isUntimed: Boolean = name.endsWith(".txt", ignoreCase = true),
)

internal data class RecentLyricsUiState(
    val currentItem: LocalLyricsUiItem?,
    val recentLyrics: List<LocalLyricsUiItem>,
    val media: CurrentMediaUiInfo?,
)

internal data class SavedLyricsUiState(
    val lyrics: List<LocalLyricsUiItem>,
)

internal data class LyricsSettingsUiState(
    val selectedLyricsSources: List<LyricsSearchSource>,
    val lyricsSourceOptions: List<LyricsSearchSource>,
    val autoSearchOnline: Boolean,
    val autoSaveLocal: Boolean,
    val lyricsDirectoryPath: String,
    val searchOptions: LyricsSearchOptions,
)

internal data class LanguageOptionUiItem(
    val mode: String,
    val title: String,
    val subtitle: String? = null,
)

internal data class LanguageSettingsUiState(
    val displayName: String,
    val currentMode: String,
    val options: List<LanguageOptionUiItem>,
)
