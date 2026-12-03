package com.andsi.airlyrics.settings.store

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LyricsSettingsStoreTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun getSettings_returnsDefaultsWhenNothingWasSaved() {
        val settings = LyricsSettingsStore.getSettings(context)

        assertEquals(emptyList<LyricsSearchSource>(), settings.lyricsSearchSources)
        assertTrue(settings.autoSearchOnline)
        assertTrue(settings.autoSaveLocal)
        assertEquals(LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION, settings.contentDisplayMode)
        assertEquals(LyricsScriptPreference.NONE, settings.scriptPreference)
        assertEquals(LyricsLineDisplayMode.CURRENT_ONLY, settings.lineDisplayMode)
        assertEquals(LyricsSwitchAnimationMode.FADE, settings.switchAnimationMode)
        assertFalse(settings.wordByWordLyricsEnabled)
    }

    @Test
    fun getSettings_migratesTheRemovedAutoMode() {
        context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE).edit()
            .putString("content_display_mode", "auto")
            .commit()

        val settings = LyricsSettingsStore.getSettings(context)

        assertEquals(LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION, settings.contentDisplayMode)
    }

    @Test
    fun setLyricsSearchSources_roundTripsInExactOrderAndMirrorsFirstSource() {
        val sources = listOf(
            LyricsSearchSource.LRCLIB,
            LyricsSearchSource.NETEASE,
            LyricsSearchSource.MUSIXMATCH
        )

        LyricsSettingsStore.setLyricsSearchSources(context, sources)

        assertEquals(sources, LyricsSettingsStore.getLyricsSearchSources(context))
        val preferences = context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)
        assertEquals("lrclib,netease,musixmatch", preferences.getString("lyrics_source_order", null))
        assertEquals("lrclib", preferences.getString("lyrics_source", null))
    }

    @Test
    fun setLyricsSearchSources_filtersCompatibilityValuesAndDuplicates() {
        LyricsSettingsStore.setLyricsSearchSources(
            context,
            listOf(
                LyricsSearchSource.LOCAL_ONLY,
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.LRCLIB
            )
        )

        assertEquals(
            listOf(LyricsSearchSource.LRCLIB, LyricsSearchSource.NETEASE),
            LyricsSettingsStore.getLyricsSearchSources(context)
        )
    }

    @Test
    fun setLyricsSearchSources_roundTripsExplicitEmptySelection() {
        LyricsSettingsStore.setLyricsSearchSources(context, emptyList())

        assertEquals(
            emptyList<LyricsSearchSource>(),
            LyricsSettingsStore.getLyricsSearchSources(context)
        )
        val preferences = context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)
        assertEquals("", preferences.getString("lyrics_source_order", null))
        assertEquals(
            LyricsSearchSource.LOCAL_ONLY.key,
            preferences.getString("lyrics_source", null)
        )
    }

    @Test
    fun setLyricsSearchSources_normalizesLegacyLocalOnlyToExplicitEmptySelection() {
        LyricsSettingsStore.setLyricsSearchSources(
            context,
            listOf(LyricsSearchSource.LOCAL_ONLY)
        )

        assertEquals(
            emptyList<LyricsSearchSource>(),
            LyricsSettingsStore.getLyricsSearchSources(context)
        )
        val preferences = context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)
        assertEquals("", preferences.getString("lyrics_source_order", null))
        assertEquals(
            LyricsSearchSource.LOCAL_ONLY.key,
            preferences.getString("lyrics_source", null)
        )
    }

    @Test
    fun getLyricsSearchSources_readsEveryLegacyOnlineSourceAsSingleton() {
        val preferences = context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)

        LyricsSearchSource.onlineSources.forEach { source ->
            preferences.edit().clear().putString("lyrics_source", source.key).commit()

            assertEquals(
                listOf(source),
                LyricsSettingsStore.getLyricsSearchSources(context)
            )
        }
    }

    @Test
    fun getSettings_readsLegacyLocalOnlyAsEmptySelectionWithAutomaticSearchOff() {
        context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE).edit()
            .putString("lyrics_source", LyricsSearchSource.LOCAL_ONLY.key)
            .putBoolean("auto_search_online", true)
            .commit()

        val settings = LyricsSettingsStore.getSettings(context)

        assertEquals(emptyList<LyricsSearchSource>(), settings.lyricsSearchSources)
        assertFalse(settings.autoSearchOnline)
    }

    @Test
    fun getSettings_readsUnknownLegacySourceAsEmptySelectionWithAutomaticSearchOff() {
        context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE).edit()
            .putString("lyrics_source", "unknown-provider")
            .putBoolean("auto_search_online", true)
            .commit()

        val settings = LyricsSettingsStore.getSettings(context)

        assertEquals(emptyList<LyricsSearchSource>(), settings.lyricsSearchSources)
        assertFalse(settings.autoSearchOnline)
    }

    @Test
    fun getLyricsSearchSources_normalizesPersistedOrderAndPrefersItOverLegacySource() {
        context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE).edit()
            .putString(
                "lyrics_source_order",
                "lrclib,unknown-provider,lrclib,local_only,,musixmatch"
            )
            .putString("lyrics_source", LyricsSearchSource.LOCAL_ONLY.key)
            .commit()

        assertEquals(
            listOf(LyricsSearchSource.LRCLIB, LyricsSearchSource.MUSIXMATCH),
            LyricsSettingsStore.getLyricsSearchSources(context)
        )
        assertTrue(LyricsSettingsStore.isAutoSearchOnlineEnabled(context))
    }

    @Test
    fun getLyricsSearchSources_invalidPersistedOrderFallsBackToLegacySource() {
        context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE).edit()
            .putString("lyrics_source_order", "unknown-provider,local_only")
            .putString("lyrics_source", LyricsSearchSource.LRCLIB.key)
            .commit()

        assertEquals(
            listOf(LyricsSearchSource.LRCLIB),
            LyricsSettingsStore.getLyricsSearchSources(context)
        )
    }

    @Test
    fun getLyricsSearchSources_explicitEmptyOrderOverridesLegacyOnlineSource() {
        context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE).edit()
            .putString("lyrics_source_order", "")
            .putString("lyrics_source", LyricsSearchSource.LRCLIB.key)
            .commit()

        assertEquals(
            emptyList<LyricsSearchSource>(),
            LyricsSettingsStore.getLyricsSearchSources(context)
        )
    }

    @Test
    fun setAutoSearchOnlineEnabled_falsePreservesOrderForManualSearch() {
        val sources = listOf(LyricsSearchSource.MUSIXMATCH, LyricsSearchSource.LRCLIB)
        LyricsSettingsStore.setLyricsSearchSources(context, sources)
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, false)

        val settings = LyricsSettingsStore.getSettings(context)
        assertEquals(sources, settings.lyricsSearchSources)
        assertFalse(settings.autoSearchOnline)
    }

    @Test
    fun setAutoSearchOnlineEnabled_truePreservesExistingOrder() {
        val sources = listOf(LyricsSearchSource.LRCLIB, LyricsSearchSource.MUSIXMATCH)
        LyricsSettingsStore.setLyricsSearchSources(context, sources)
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, false)

        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, true)

        assertEquals(sources, LyricsSettingsStore.getLyricsSearchSources(context))
        assertTrue(LyricsSettingsStore.isAutoSearchOnlineEnabled(context))
    }

    @Test
    fun setAutoSearchOnlineEnabled_trueDoesNotReplaceExplicitEmptySelection() {
        LyricsSettingsStore.setLyricsSearchSources(context, emptyList())
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, false)

        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, true)

        assertEquals(
            emptyList<LyricsSearchSource>(),
            LyricsSettingsStore.getLyricsSearchSources(context)
        )
        assertTrue(LyricsSettingsStore.isAutoSearchOnlineEnabled(context))
        val preferences = context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)
        assertEquals("", preferences.getString("lyrics_source_order", null))
        assertEquals(
            LyricsSearchSource.LOCAL_ONLY.key,
            preferences.getString("lyrics_source", null)
        )
    }

    @Test
    fun enablingAutomaticSearchWithoutSavedSourcesKeepsSelectionEmpty() {
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, false)
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, true)

        val settings = LyricsSettingsStore.getSettings(context)
        assertEquals(emptyList<LyricsSearchSource>(), settings.lyricsSearchSources)
        assertTrue(settings.autoSearchOnline)
    }

    @Test
    fun selectingSourcesDoesNotChangeAutomaticSearchPreference() {
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, false)
        LyricsSettingsStore.setLyricsSearchSources(
            context,
            listOf(LyricsSearchSource.MUSIXMATCH, LyricsSearchSource.LRCLIB)
        )

        assertFalse(LyricsSettingsStore.isAutoSearchOnlineEnabled(context))
    }

    @Test
    fun enablingAutomaticSearchMigratesPersistedLegacyLocalOnlySource() {
        val preferences = context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)
        preferences.edit()
            .putString("lyrics_source", LyricsSearchSource.LOCAL_ONLY.key)
            .putBoolean("auto_search_online", false)
            .commit()

        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, true)

        assertEquals(
            emptyList<LyricsSearchSource>(),
            LyricsSettingsStore.getLyricsSearchSources(context)
        )
        assertEquals("", preferences.getString("lyrics_source_order", null))
        assertEquals("local_only", preferences.getString("lyrics_source", null))
        assertTrue(LyricsSettingsStore.isAutoSearchOnlineEnabled(context))
    }

    @Test
    fun displayModeSettingsRoundTrip() {
        LyricsSettingsStore.setContentDisplayMode(context, LyricsContentDisplayMode.TRANSLATION_ONLY)
        LyricsSettingsStore.setLineDisplayMode(context, LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT)
        LyricsSettingsStore.setSwitchAnimationMode(context, LyricsSwitchAnimationMode.FADE)
        LyricsSettingsStore.setWordByWordLyricsEnabled(context, true)
        LyricsSettingsStore.setAutoSaveLocalEnabled(context, false)

        val settings = LyricsSettingsStore.getSettings(context)

        assertEquals(LyricsContentDisplayMode.TRANSLATION_ONLY, settings.contentDisplayMode)
        assertEquals(LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT, settings.lineDisplayMode)
        assertEquals(LyricsSwitchAnimationMode.FADE, settings.switchAnimationMode)
        assertTrue(settings.wordByWordLyricsEnabled)
        assertFalse(settings.autoSaveLocal)
    }

    @Test
    fun retiredSwitchAnimationsFallBackToSoftFade() {
        val preferences = context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)
        for (key in listOf("slide_up", "scale_fade")) {
            preferences.edit().putString("switch_animation_mode", key).commit()
            assertEquals(LyricsSwitchAnimationMode.FADE, LyricsSettingsStore.getSwitchAnimationMode(context))
        }
    }

    @Test
    fun interludeSettings_persistTheSwitchAndKeepTheIntervalAtLeastFiveSeconds() {
        assertFalse(LyricsSettingsStore.getInterludeSettings(context).enabled)
        assertEquals(9, LyricsSettingsStore.getInterludeSettings(context).minimumIntervalSeconds)

        LyricsSettingsStore.setInterludeMinimumIntervalSeconds(context, 7)
        LyricsSettingsStore.setInterludeAnimationEnabled(context, true)
        val enabledSettings = LyricsSettingsStore.getInterludeSettings(context)
        assertTrue(enabledSettings.enabled)
        assertEquals(7, enabledSettings.minimumIntervalSeconds)

        LyricsSettingsStore.setInterludeMinimumIntervalSeconds(context, 4)
        val preferences = context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)
        assertEquals(5, preferences.getInt("interlude_minimum_interval_seconds", 0))

        preferences.edit().putInt("interlude_minimum_interval_seconds", 2).commit()
        assertEquals(5, LyricsSettingsStore.getInterludeSettings(context).minimumIntervalSeconds)
    }

    @Test
    fun wordByWordLyricsEnabled_usesCompatibilityPreferenceKey() {
        val preferences = context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)

        LyricsSettingsStore.setWordByWordLyricsEnabled(context, true)

        assertTrue(preferences.contains("karaoke_lyrics_enabled"))
        assertTrue(preferences.getBoolean("karaoke_lyrics_enabled", false))

        preferences.edit()
            .clear()
            .putBoolean("karaoke_lyrics_enabled", true)
            .commit()

        assertTrue(LyricsSettingsStore.isWordByWordLyricsEnabled(context))
    }

}
