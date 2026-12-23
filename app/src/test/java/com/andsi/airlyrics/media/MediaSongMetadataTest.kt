package com.andsi.airlyrics.media

import android.media.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MediaSongMetadataTest {
    @Test
    fun radioRulesArePerPlayerAndSurviveReloadUntilReset() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val raw = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Station")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Kick Bong - Vaporum")
            .build()
        val original = MediaSongMetadata("Station", "Kick Bong - Vaporum")
        val rule = requireNotNull(MediaRule.compile(SongField.ARTIST, MediaRule.EXAMPLE, skipUnmatched = false))
        try {
            MediaRules.save(context, "radio", rule)
            MediaRules.load(context)
            assertEquals(MediaSongMetadata("Vaporum", "Kick Bong"), resolveMediaSongMetadata("radio", raw))
            assertEquals(original, resolveMediaSongMetadata("other", raw))
            val station = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Station").build()
            assertEquals(MediaSongMetadata("Station", null), resolveMediaSongMetadata("radio", station))
            MediaRules.save(context, "radio", requireNotNull(MediaRule.compile(SongField.ARTIST, MediaRule.EXAMPLE, skipUnmatched = true)))
            assertEquals(MediaSongMetadata(null, null), resolveMediaSongMetadata("radio", station))
            MediaRules.load(context)
            assertEquals(MediaSongMetadata("Station", null), resolveMediaSongMetadata("radio", station))
            assertEquals(MediaSongMetadata("Vaporum", "Kick Bong"), resolveMediaSongMetadata("radio", raw))
        } finally {
            MediaRules.save(context, "radio", null)
        }
        MediaRules.load(context)
        assertEquals(original, resolveMediaSongMetadata("radio", raw))
    }

    @Test
    fun invalidOrIncompleteRulesCannotReplaceSongIdentity() {
        for (expression in listOf("(", ".*", "(?<artist>.+)", "(?<title>.+)", "(?<title>.+)(?<artist>")) {
            assertEquals(null, MediaRule.compile(SongField.TITLE, expression, skipUnmatched = false))
        }
        val rule = requireNotNull(MediaRule.compile(SongField.ALBUM, MediaRule.EXAMPLE, skipUnmatched = false))
        fun album(value: String) = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_ALBUM, value).build()
        assertEquals(null, rule.extract(album("Station -   ")))
        assertEquals(MediaSongMetadata("Vaporum", "Kick Bong"), rule.extract(album("Kick Bong - Vaporum")))
    }

    @Test
    fun neteaseUsesCompleteDisplayPairInsteadOfBluetoothLyrics() {
        val metadata = metadata("再见太难", "利得汇")
        assertEquals(
            MediaSongMetadata("再见太难", "利得汇"),
            resolveMediaSongMetadata("com.netease.cloudmusic", metadata),
        )
    }

    @Test
    fun incompleteDisplayPairFallsBackTogether() {
        listOf(null, "", "  ").forEach { missing ->
            listOf(metadata(missing, "利得汇"), metadata("再见太难", missing)).forEach {
                assertEquals(
                    MediaSongMetadata("说再见太难", "再见太难 - 利得汇"),
                    resolveMediaSongMetadata("com.netease.cloudmusic", it),
                )
            }
        }
    }

    @Test
    fun otherPlayersKeepStandardFieldsEvenWithDisplayPair() {
        assertEquals(
            MediaSongMetadata("说再见太难", "再见太难 - 利得汇"),
            resolveMediaSongMetadata("other.player", metadata("再见太难", "利得汇")),
        )
    }

    @Test
    fun standardFieldsPreserveAlbumArtistFallbackAndEmptyArtist() {
        val base = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, "偿还")
            .putString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST, "王菲")
        for (pkg in listOf("com.netease.cloudmusic", "other.player")) {
            assertEquals(MediaSongMetadata("偿还", "王菲"), resolveMediaSongMetadata(pkg, base.build()))
            assertEquals(
                MediaSongMetadata("偿还", ""),
                resolveMediaSongMetadata(
                    pkg, MediaMetadata.Builder(base.build())
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "").build(),
                ),
            )
            assertEquals(MediaSongMetadata(null, null), resolveMediaSongMetadata(pkg, null))
        }
    }

    private fun metadata(title: String?, artist: String?): MediaMetadata = MediaMetadata.Builder()
        .putString(MediaMetadata.METADATA_KEY_TITLE, "说再见太难")
        .putString(MediaMetadata.METADATA_KEY_ARTIST, "再见太难 - 利得汇")
        .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
        .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, artist)
        .build()
}
