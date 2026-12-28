package com.andsi.airlyrics.lyrics.importer

import com.andsi.airlyrics.core.model.SongIdentity
import org.junit.Assert.*
import org.junit.Test

class BatchLyricsMatcherTest {
    private val first = target("one", "Song One", "Artist")
    private val second = target("two", "Song Two", "Artist")

    @Test fun metadataAndBothFilenameOrdersMatchOnlySelectedSongs() {
        val docs = listOf(
            BatchLyricsMatcher.Document("unrelated.lrc", "  SONG ONE ", "artist"),
            BatchLyricsMatcher.Document("Artist - Song Two.lrc"), BatchLyricsMatcher.Document("not selected.lrc"),
        )
        val matches = BatchLyricsMatcher.match(docs, listOf(first, second))
        assertEquals(listOf("one", "two", null), matches.map { it.target?.key })
        assertEquals(BatchLyricsMatcher.Problem.NO_MATCH, matches.last().problem)
        assertEquals("two", BatchLyricsMatcher.match(listOf(BatchLyricsMatcher.Document("Song Two - Artist.ttml")), listOf(first, second)).single().target?.key)
    }

    @Test fun titleOnlyRequiresUniqueCandidateAndDoesNotMergeVersions() {
        val alternate = target("live", "Song One", "Artist", 240_000)
        val result = BatchLyricsMatcher.match(listOf(BatchLyricsMatcher.Document("Song One.lrc")), listOf(first, alternate))
        assertEquals(BatchLyricsMatcher.Problem.AMBIGUOUS, result.single().problem)
    }

    @Test fun conflictingArtistTagCannotBeOverriddenByFilename() {
        val result = BatchLyricsMatcher.match(listOf(BatchLyricsMatcher.Document("Artist - Song One.lrc", artist = "Other")), listOf(first, second))
        assertEquals(BatchLyricsMatcher.Problem.NO_MATCH, result.single().problem)
    }

    @Test fun multipleFilesForOneSongAreAllSkippedRegardlessOfOrder() {
        val docs = listOf(BatchLyricsMatcher.Document("Artist - Song One.lrc"), BatchLyricsMatcher.Document("Song One.ttml"))
        for (ordered in listOf(docs, docs.reversed())) {
            val matches = BatchLyricsMatcher.match(ordered, listOf(first, second))
            assertEquals(listOf(null, null), matches.map { it.target })
            assertEquals(List(2) { BatchLyricsMatcher.Problem.DUPLICATE }, matches.map { it.problem })
            val mixed = BatchLyricsMatcher.match(ordered + BatchLyricsMatcher.Document("Song Two.lrc"), listOf(first, second))
            assertEquals(listOf(null, null, second), mixed.map { it.target })
            assertEquals(listOf(BatchLyricsMatcher.Problem.DUPLICATE, BatchLyricsMatcher.Problem.DUPLICATE, null), mixed.map { it.problem })
        }
    }

    @Test fun oneSelectedSongAndOneFileAreAnExplicitMapping() {
        assertEquals(first, BatchLyricsMatcher.match(listOf(BatchLyricsMatcher.Document("anything.lrc")), listOf(first)).single().target)
    }

    @Test fun missingIdentityIsNeverAnImportTarget() {
        assertEquals(
            BatchLyricsMatcher.Problem.NO_MATCH,
            BatchLyricsMatcher.match(listOf(BatchLyricsMatcher.Document("anything.lrc")), listOf(target("legacy", "", ""))).single().problem,
        )
    }

    @Test fun filenamesContainingHyphensKeepTheFullTitle() {
        val song = target("hyphen", "Song - Live", "A - B")
        assertEquals(song, BatchLyricsMatcher.match(listOf(BatchLyricsMatcher.Document("A - B - Song - Live.lrc")), listOf(song, first)).single().target)
    }

    @Test fun exportedIdentityMustBeSelectedAndNeverFallsBackToAnotherSong() {
        val doc = BatchLyricsMatcher.Document("Song Two.lrc", targetKey = first.key)
        assertEquals(first, BatchLyricsMatcher.match(listOf(doc), listOf(first, second)).single().target)
        assertEquals(
            BatchLyricsMatcher.Problem.NO_MATCH,
            BatchLyricsMatcher.match(listOf(doc), listOf(second)).single().problem,
        )
    }

    @Test fun explicitKeysKeepTheFirstEligibleTargetAndRequireExactKeys() {
        val targets = listOf(target("one", " \t", ""), first, target("one", "Other", "Artist"), second)
        val docs = listOf(
            BatchLyricsMatcher.Document("Song One.lrc", targetKey = "two"),
            BatchLyricsMatcher.Document("Song Two.lrc", "Other", "Unknown", "one"),
            BatchLyricsMatcher.Document("Song One.lrc", targetKey = "ONE"),
            BatchLyricsMatcher.Document("Song Two.lrc", targetKey = " two "),
        )
        assertEquals(
            listOf(
                BatchLyricsMatcher.Match(second),
                BatchLyricsMatcher.Match(first),
                BatchLyricsMatcher.Match(problem = BatchLyricsMatcher.Problem.NO_MATCH),
                BatchLyricsMatcher.Match(problem = BatchLyricsMatcher.Problem.NO_MATCH),
            ),
            BatchLyricsMatcher.match(docs, targets),
        )
    }

    @Test fun oneFileMapsDirectlyOnlyWhenOneDistinctEligibleTargetRemains() {
        val docs = listOf(BatchLyricsMatcher.Document("unrelated.lrc", "Other", "Unknown"))
        val targets = listOf(target("blank", " ", ""), first, target("one", "Other", "Unknown"))
        assertEquals(listOf(BatchLyricsMatcher.Match(first)), BatchLyricsMatcher.match(docs, targets))
        assertEquals(
            listOf(BatchLyricsMatcher.Match(problem = BatchLyricsMatcher.Problem.NO_MATCH)),
            BatchLyricsMatcher.match(docs, targets + second),
        )
    }

    @Test fun mixedKeysAndFilenamesShareDuplicatesWithoutConsumingAmbiguousCandidates() {
        val alternate = target("live", "Song One", "Artist", 240_000)
        val docs = listOf(
            BatchLyricsMatcher.Document("ignored.lrc", targetKey = "two"),
            BatchLyricsMatcher.Document("Song One.lrc"),
            BatchLyricsMatcher.Document(" ARTIST\t-  song\nTWO.ttml", targetKey = " \t"),
            BatchLyricsMatcher.Document("ignored.lrc", targetKey = "one"),
        )
        assertEquals(
            listOf(
                BatchLyricsMatcher.Match(problem = BatchLyricsMatcher.Problem.DUPLICATE),
                BatchLyricsMatcher.Match(problem = BatchLyricsMatcher.Problem.AMBIGUOUS),
                BatchLyricsMatcher.Match(problem = BatchLyricsMatcher.Problem.DUPLICATE),
                BatchLyricsMatcher.Match(first),
            ),
            BatchLyricsMatcher.match(docs, listOf(first, alternate, second)),
        )
    }

    @Test fun oneFileAmongManyMatchesNormalizedTagsAndDoesNotInventAnArtist() {
        val solo = target("solo", "  Solo\tSong ", " ")
        val targets = listOf(first, solo, second)
        fun match(document: BatchLyricsMatcher.Document) = BatchLyricsMatcher.match(listOf(document), targets).single()

        assertEquals(
            BatchLyricsMatcher.Match(second),
            match(BatchLyricsMatcher.Document("Song One.lrc", " song\nTWO ", "ARTIST")),
        )
        assertEquals(BatchLyricsMatcher.Match(solo), match(BatchLyricsMatcher.Document("solo  song.lrc")))
        assertEquals(
            BatchLyricsMatcher.Match(problem = BatchLyricsMatcher.Problem.NO_MATCH),
            match(BatchLyricsMatcher.Document("Solo Song - .lrc")),
        )
    }

    @Test fun identicalArtistAndTitleCountOnceAndFilenameAliasesAreNotTags() {
        val same = target("same", "Echo", "Echo")
        val literal = target("literal", "Echo - Echo", "Band")
        val docs = listOf(
            BatchLyricsMatcher.Document("Echo - Echo.lrc", artist = "Echo"),
            BatchLyricsMatcher.Document("Echo - Echo.lrc"),
            BatchLyricsMatcher.Document("ignored.lrc", title = "Echo - Echo"),
        )

        assertEquals(
            listOf(
                BatchLyricsMatcher.Match(same),
                BatchLyricsMatcher.Match(problem = BatchLyricsMatcher.Problem.AMBIGUOUS),
                BatchLyricsMatcher.Match(literal),
            ),
            BatchLyricsMatcher.match(docs, listOf(same, literal)),
        )
    }

    private fun target(key: String, title: String, artist: String, duration: Long = 180_000) =
        BatchLyricsMatcher.Target(key, SongIdentity(title, artist, durationMs = duration))
}
