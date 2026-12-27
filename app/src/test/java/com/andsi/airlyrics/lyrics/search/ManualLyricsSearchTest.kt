package com.andsi.airlyrics.lyrics.search

import com.andsi.airlyrics.testutil.seedPlainLyrics
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.text.Spanned
import android.text.style.URLSpan
import androidx.core.content.ContextCompat
import com.andsi.airlyrics.core.model.*
import com.andsi.airlyrics.i18n.lyrics.localizedUnisonAttributionTitle
import com.andsi.airlyrics.lyrics.*
import com.andsi.airlyrics.lyrics.providers.LocalLyricsProvider
import com.andsi.airlyrics.lyrics.providers.spicyFixture
import com.andsi.airlyrics.lyrics.storage.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class ManualLyricsSearchTest: LyricsStorageTestBase() {
    private val target=SongIdentity("Original","Artist","Album",200000)
    private val candidate=LyricsCandidate(LyricsSearchSource.NETEASE,"123",target.copy(title="Alias"),0.9)
    private fun token()=LyricsLookupCancellationToken(target.storageKey(),1)
    private fun lyrics()=LyricsProviderResult("netease","NetEase","[00:01.00]Chosen lyrics",matchedTitle="Alias")
    private fun saveLocal(source:String=LyricsStorage.PROVENANCE_MANUAL_IMPORT) {
        assertTrue(
            seedPlainLyrics(
                context,target.title,target.artist,target.durationMs,
                "[00:01.00]Existing lyrics",target.album,source,"local",
            ),
        )
    }
    @Test fun pastedSpotifyIdFetchesOnlyLyricsWithoutInventingMetadataOrWriting() {
        val id="5l94Up12BJSjhH7Mhr2ji4"
        val requests=mutableListOf<JSONObject>()
        val service=ManualLyricsSearch(context) { request,_ ->
            requests += JSONObject(request)
            JSONObject(spicyFixture()).apply {
                getJSONObject("track").put("id",id).put("title","").put("artist","").put("duration_ms",0)
                getJSONObject("response").getJSONObject("Body").put("id",id)
            }.toString()
        }
        val found=service.fetchLyricsBySpotifyTrackId(id,null,target,token())!!
        assertTrue(found.candidate.spotifyIdMatch)
        assertEquals("",found.candidate.song.title)
        assertEquals(0L,found.candidate.song.durationMs)
        assertTrue(found.lyrics.lineLrc.isNotBlank())
        assertEquals("fetch",requests.single().getString("operation"))
        assertEquals(id,requests.single().getJSONObject("track").getString("id"))
        assertEquals("",requests.single().getJSONObject("track").getString("title"))
        assertNull(ManualLyricsSelectionStore.read(context,target))
        assertTrue(SpicyLyricsCache.forContext(context).list().isEmpty())
    }

    @Test fun spotifyIdResultsUseReturnedMetadataAndKeepActualTimingType() {
        val id = "5l94Up12BJSjhH7Mhr2ji4"
        for ((type, precision) in listOf("Line" to LyricsPrecision.LINE, "Syllable" to LyricsPrecision.WORD)) {
            val song = SongIdentity("Fetched song", "Fetched artist", "Fetched album", 10000)
            val service = ManualLyricsSearch(context) { _, _ ->
                JSONObject(spicyFixture(type)).apply {
                    getJSONObject("track").put("id", id).put("title", song.title)
                        .put("artist", song.artist).put("album", song.album)
                    getJSONObject("response").getJSONObject("Body").put("id", id)
                }.toString()
            }
            val found = service.fetchLyricsBySpotifyTrackId(id, null, target, token())!!
            assertEquals(song, found.candidate.song)
            assertEquals(id, found.candidate.id)
            assertTrue(found.candidate.spotifyIdMatch)
            assertEquals(precision, found.lyrics.precision)
            assertEquals(type == "Syllable", found.lyrics.wordByWordLines.isNotEmpty())
            assertNull(ManualLyricsSelectionStore.read(context, target))
            assertTrue(SpicyLyricsCache.forContext(context).list().isEmpty())
        }
    }

    @Test fun previewFetchUsesExactIdAndNeverWritesLyrics() {
        val requests=mutableListOf<JSONObject>()
        val service=ManualLyricsSearch(context) { request,_ ->
            requests+=JSONObject(request)
            """{"ok":true,"id":"123","lrc":"[00:01.00]Chosen lyrics"}"""
        }
        saveLocal()
        val preview=service.fetchCandidateLyrics(candidate,target,token())
        assertEquals("Chosen lyrics",(preview as ManualLyricsFetchResult.Available).lyrics.lineLrc.substringAfter(']'))
        assertEquals(1,requests.size)
        assertEquals("fetch",requests.single().getString("operation"))
        assertEquals("123",requests.single().getJSONObject("track").getString("id"))
        assertTrue(LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs)!!.contains("Existing lyrics"))
    }
    @Test fun wrongIdIsRejectedWithoutReplacingSavedLyrics() {
        saveLocal()
        val service=ManualLyricsSearch(context) { _,_-> """{"ok":true,"id":"other","lrc":"[00:01.00]Wrong"}""" }
        assertTrue(runCatching { service.fetchCandidateLyrics(candidate,target,token()) }.isFailure)
        assertTrue(LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs)!!.contains("Existing lyrics"))
    }
    @Test fun unisonPreviewAppliesTheSelectedVersionAndSurvivesOfflineReload() = observeCommits { changes ->
        val source = requireNotNull(LyricsSearchSource.fromKeyOrNull("unison")) { "Unison is missing from lyrics sources" }
        val requests = mutableListOf<JSONObject>()
        val selectedLyrics = "[00:03.00]Selected version"
        val expectedOrigin = unisonOrigin(42L, "Contributor")
        val service = ManualLyricsSearch(context) { request, _ ->
            val payload = JSONObject(request)
            requests += payload
            assertEquals("unison", payload.getString("provider"))
            when (payload.getString("operation")) {
                "search" -> JSONObject().put("ok", true)
                    .put("candidates", org.json.JSONArray().put(unisonTrack("41")).put(unisonTrack("42")))
                    .toString()
                "fetch" -> JSONObject().put("ok", true)
                    .put("track", unisonTrack("42"))
                    .put("video_id", "testVideoId")
                    .put("submitter", JSONObject().put("keyId", "0123456789abcdef".repeat(4)).put("displayName", "Contributor"))
                    .put("format", "lrc")
                    .put("lyrics", selectedLyrics)
                    .toString()
                else -> error("Unexpected Unison operation")
            }
        }
        saveLocal()

        val candidates = service.searchCandidates(source, target, token())
        assertEquals(listOf("41", "42"), candidates.map { it.id })
        val preview = service.fetchCandidateLyrics(candidates[1], target, token()) as ManualLyricsFetchResult.Available
        assertEquals("42", requests.last().getJSONObject("track").getString("id"))
        assertEquals(selectedLyrics, preview.lyrics.lineLrc)
        assertEquals(expectedOrigin, preview.lyrics.unisonOrigin)
        assertEquals("[00:01.00]Existing lyrics", LyricsStorage.readLyricsText(context, target.title, target.artist, target.durationMs))
        assertNull(LyricsStorage.readLyricsTextInfo(context, target.title, target.artist, target.durationMs)?.unisonOrigin)
        assertFalse(service.apply(target, preview.lyrics, token(), null))
        ShadowLooper.idleMainLooper()
        assertTrue(changes.isEmpty())

        val revision = requireNotNull(service.protectedRevision(target))
        assertTrue(service.apply(target, preview.lyrics, token(), revision))
        ShadowLooper.idleMainLooper()

        val lookup = LyricsLookupRequest(context, target.title, target.artist, target.album, target.durationMs)
        val reloaded = requireNotNull(LocalLyricsProvider.fetch(lookup).getOrThrow())
        assertEquals(selectedLyrics, reloaded.lineLrc)
        assertEquals(expectedOrigin, reloaded.unisonOrigin)
        assertEquals("unison", LyricsStorage.readLyricsTextInfo(context, target.title, target.artist, target.durationMs)?.providerId)
        assertEquals(listOf(LyricsChange.updated(target) to selectedLyrics), changes)
        assertEquals(listOf("search", "fetch"), requests.map { it.getString("operation") })

        val attribution = requireNotNull(
            lyricsAttribution(reloaded.unisonOrigin, reloaded.access) {
                context.localizedUnisonAttributionTitle()
            },
        )
        val credits = attribution.displayText() as Spanned
        assertEquals(
            setOf(
                "https://unison.betterlyrics.org/song/testVideoId",
                "https://unison.betterlyrics.org/curator/0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            ),
            credits.getSpans(0, credits.length, URLSpan::class.java).map { it.url }.toSet(),
        )
        val item = LyricsStorage.listAllLyrics(context).single()
        val plain = LyricsStorage.LocalLyricsEditTarget.PLAIN
        assertEquals(expectedOrigin, LyricsStorage.unisonOriginForItem(context, item.indexKey, plain))
        val edited = "[00:03.00]Edited version"
        assertTrue(LyricsStorage.updateLyricsItemTextWithResult(context, item, edited).saved)
        val editedResult = requireNotNull(LocalLyricsProvider.fetch(lookup).getOrThrow())
        assertEquals(edited, editedResult.lineLrc)
        assertEquals(expectedOrigin, editedResult.unisonOrigin)
    }

    @Test fun aSavedLineVersionKeepsItsCreditWhenAnotherUnisonVersionHasWordTiming() {
        val earlier = unisonOrigin(41L, "Earlier contributor")
        val chosen = unisonOrigin(42L, "Later contributor")
        val word = WordByWordLine(1_000L, 2_000L, "Earlier", listOf(WordByWordSegment("Earlier", 1_000L, 2_000L)))
        val service = ManualLyricsSearch(context)
        assertTrue(
            service.apply(
                target, LyricsProviderResult(
                    "unison", "Unison", "[00:01.00]Earlier", wordByWordLines = listOf(word), unisonOrigin = earlier,
                ), token(), null,
            ),
        )
        assertTrue(
            service.apply(
                target, LyricsProviderResult(
                    "unison", "Unison", "[00:01.00]Later", unisonOrigin = chosen,
                ), token(), service.protectedRevision(target),
            ),
        )

        val item = LyricsStorage.listAllLyrics(context).single()
        assertEquals(earlier, LyricsStorage.unisonOriginForItem(context, item.indexKey, LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD))
        ManualLyricsSelectionStore.forget(context, target)

        val playback = requireNotNull(
            LyricsRepository.lookupLyricsForPlayback(
                context,
                LyricsSettings(emptyList(), autoSearchOnline = false, autoSaveLocal = false, wordByWordLyricsEnabled = true),
                target.title, target.artist, target.album, target.durationMs,
            ).getOrThrow(),
        )
        assertEquals("[00:01.00]Later", playback.lineLrc)
        assertEquals(chosen, playback.unisonOrigin)
        assertTrue(playback.wordByWordLines.isEmpty())
    }

    private fun unisonOrigin(id: Long, name: String) =
        UnisonLyricsOrigin(id, "testVideoId", "0123456789abcdef".repeat(4), name)

    private fun unisonTrack(id: String): JSONObject = JSONObject()
        .put("id", id)
        .put("title", "Matched recording")
        .put("artist", target.artist)
        .put("album", target.album)
        .put("duration_ms", target.durationMs)
        .put("score", 0.9)

    @Test fun protectedFileRequiresApprovalAndSelectionSurvivesNewReader() = observeCommits { changes ->
        saveLocal()
        val service=ManualLyricsSearch(context)
        assertFalse(service.apply(target,lyrics(),token(),null))
        ShadowLooper.idleMainLooper()
        assertTrue(changes.isEmpty())

        val revision=service.protectedRevision(target)
        assertNotNull(revision)
        assertTrue(service.apply(target,lyrics(),token(),revision))
        ShadowLooper.idleMainLooper()
        assertEquals(listOf(LyricsChange.updated(target) to lyrics().lineLrc), changes)
        val selected=ManualLyricsSelectionStore.read(context,target)
        assertNotNull(selected)
        assertTrue(selected!!.result.selectedManually)
        assertEquals(target.title,selected.result.matchedTitle)
        assertTrue(selected.result.lineLrc.contains("Chosen lyrics"))
        assertNull(ManualLyricsSelectionStore.read(context,candidate.song))
    }
    @Test fun selectingPlainLyricsPreservesWordFileAndAvoidsMixing() {
        val imported=LyricsStorage.importWordByWordLyricsFromUriWithResult(
            context,
            writeImportFile("words.lrc","[00:01.00]<00:01.00>Old <00:02.00>words"),target.title,target.artist,target.durationMs,
        )
        assertTrue(imported is LyricsStorage.ImportLyricsResult.Saved)
        val service=ManualLyricsSearch(context)
        assertTrue(service.apply(target,lyrics(),token(),service.protectedRevision(target)))
        assertTrue(WordByWordLyricsStorageOps.hasWordByWordLyrics(context,target.title,target.artist,target.durationMs))
        assertFalse(LyricsStorage.hasWordByWordLyrics(context,target.title,target.artist,target.durationMs))
        val selected=ManualLyricsSelectionStore.read(context,target)!!.result
        assertTrue(selected.selectedManually)
        assertTrue(selected.wordByWordLines.isEmpty())
    }
    @Test fun cancelledApplyLeavesExistingFileAndSelectionUntouched() = observeCommits { changes ->
        saveLocal(LyricsStorage.PROVENANCE_DOWNLOADED)
        val service=ManualLyricsSearch(context)
        assertTrue(service.apply(target,lyrics(),token(),null))
        ShadowLooper.idleMainLooper()
        val previous=LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs)
        val cancelled=token().apply { cancel() }
        assertTrue(runCatching { service.apply(target,lyrics().copy(lineLrc="[00:01.00]New"),cancelled,null) }.isFailure)
        ShadowLooper.idleMainLooper()
        assertEquals(listOf(LyricsChange.updated(target) to lyrics().lineLrc), changes)
        assertEquals(previous,LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs))
        assertNotNull(ManualLyricsSelectionStore.read(context,target))
    }
    @Test fun failedSelectionCommitRollsBackPreviouslyWrittenLyrics() = observeCommits { changes ->
        saveLocal(LyricsStorage.PROVENANCE_DOWNLOADED)
        val service = ManualLyricsSearch(context)
        assertTrue(service.apply(target, lyrics(), token(), null))
        ShadowLooper.idleMainLooper()
        val previous = LyricsStorage.readLyricsText(context, target.title, target.artist, target.durationMs)
        val blocker = java.io.File(
            context.noBackupFilesDir,
            "lyrics-selections/" + target.copy(durationMs = 0).storageKey() + ".json.new",
        )
        assertTrue(blocker.mkdirs())
        java.io.File(blocker, "block").writeText("force AtomicFile.startWrite failure")
        try {
            val result = runCatching {
                service.apply(target, lyrics().copy(lineLrc = "[00:01.00]Replacement"), token(), null)
            }
            assertTrue(result.isFailure)
            ShadowLooper.idleMainLooper()
            assertEquals(listOf(LyricsChange.updated(target) to lyrics().lineLrc), changes)
            assertEquals(previous, LyricsStorage.readLyricsText(context, target.title, target.artist, target.durationMs))
            assertTrue(ManualLyricsSelectionStore.read(context, target)!!.result.lineLrc.contains("Chosen lyrics"))
        } finally {
            blocker.deleteRecursively()
        }
    }


    @Test fun emptyAndUnavailableLyricsArePreviewableWithoutWrites() {
        saveLocal()
        for (response in listOf(
            """{"ok":true,"content_state":"empty"}""",
            """{"ok":false,"error_type":"NotFound"}""",
        )) {
            val service=ManualLyricsSearch(context) { _,_ -> response }
            assertTrue(service.fetchCandidateLyrics(candidate,target,token()) is ManualLyricsFetchResult.Unavailable)
        }
        assertTrue(LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs)!!.contains("Existing lyrics"))
    }
    @Test fun mixedLyricsPreviewAndSelectionSurviveOfflinePlayback() {
        val json = requireNotNull(javaClass.classLoader?.getResourceAsStream("native-contract/native-results.json"))
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("word_success") }
        for (source in listOf(LyricsSearchSource.LRCLIB, LyricsSearchSource.MUSIXMATCH)) {
            val song = target.copy(title = source.key)
            val service = ManualLyricsSearch(context) { _, _ -> json.put("source", source.key + "-rust").toString() }
            val selected = candidate.copy(source = source)
            val preview = service.fetchCandidateLyrics(selected, song, token()) as ManualLyricsFetchResult.Available
            assertNull(ManualLyricsSelectionStore.read(context, song))
            assertEquals(LyricsPrecision.WORD, preview.lyrics.precision)
            assertTrue(service.apply(song, preview.lyrics, token(), service.protectedRevision(song)))
            val offline = requireNotNull(
                LyricsRepository.lookupLyricsForPlayback(
                    context,
                    LyricsSettings(emptyList(), autoSearchOnline = false, autoSaveLocal = false, wordByWordLyricsEnabled = true),
                    song.title, song.artist, song.album, song.durationMs,
                ).getOrThrow(),
            )
            assertEquals(preview.lyrics.wordByWordLines, offline.wordByWordLines)
            assertEquals(listOf("Go now", "Wait"), offline.wordByWordLines.map { it.text })
            assertEquals("等一下", offline.wordByWordLines.last().translatedText)
            assertEquals("now", offline.wordByWordLines.first().segments.last().text)
        }
    }

    @Test fun musixmatchMissingSubtitleAppliesEmptyLyricsToOriginalSong() {
        saveLocal()
        val selected=candidate.copy(
            source=LyricsSearchSource.MUSIXMATCH,
            song=target.copy(title="Last Dance"),
        )
        val service=ManualLyricsSearch(context) { request,_ ->
            val json=JSONObject(request)
            assertEquals("musixmatch",json.getString("provider"))
            assertEquals(selected.id,json.getJSONObject("track").getString("id"))
            """{"ok":true,"content_state":"empty","reason":"source_empty"}"""
        }
        val preview=service.fetchCandidateLyrics(selected,target,token()) as ManualLyricsFetchResult.Available
        assertEquals("",preview.lyrics.lineLrc)
        assertEquals("Last Dance",preview.lyrics.matchedTitle)
        assertTrue(service.apply(target,preview.lyrics,token(),service.protectedRevision(target)))
        assertEquals("",ManualLyricsSelectionStore.read(context,target)!!.result.lineLrc)
        assertNull(ManualLyricsSelectionStore.read(context,selected.song))
    }

    @Test fun requestErrorsDoNotBecomeEmptyLyrics() {
        for (type in listOf("NetworkError","NeedCredential","RateLimited","ParseError","RestrictedLyrics","HttpError")) {
            val service=ManualLyricsSearch(context) { _,_ ->
                """{"ok":false,"error_type":"$type"}"""
            }
            assertTrue(runCatching { service.fetchCandidateLyrics(candidate,target,token()) }.exceptionOrNull() is LyricsLookupException)
        }
    }
    @Test fun emptyChoiceReplacesExistingLyricsAndSurvivesReload() {
        saveLocal()
        val service=ManualLyricsSearch(context)
        val empty=lyrics().copy(lineLrc="")
        assertFalse(service.apply(target,empty,token(),null))
        assertTrue(service.apply(target,empty,token(),service.protectedRevision(target)))
        assertEquals("",LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs))
        repeat(2) {
            val selected=ManualLyricsSelectionStore.read(context,target)!!.result
            assertEquals("",selected.lineLrc)
            assertTrue(selected.selectedManually)
            assertTrue(selected.manualLocal)
            assertTrue(selected.wordByWordLines.isEmpty())
        }
    }
    @Test fun successfulEmptyResponsesAreAvailableWithoutSavingDuringPreview() {
        saveLocal()
        for (response in listOf(
            """{"ok":true,"content_state":"empty","reason":"source_empty"}""",
            """{"ok":true,"id":"123","lrc":""}""",
            """{"ok":true,"id":"123","lrc":"   "}""",
        )) {
            val service=ManualLyricsSearch(context) { _,_ -> response }
            val fetched=service.fetchCandidateLyrics(candidate,target,token()) as ManualLyricsFetchResult.Available
            assertTrue(fetched.lyrics.lineLrc.isBlank())
            assertTrue(LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs)!!.contains("Existing lyrics"))
        }
    }
    @Test fun nonEmptyUnusablePayloadCannotReplaceExistingLyrics() {
        saveLocal()
        for (content in listOf("[ti:Title]", "[00:01.00]", "untimed text")) {
            val service=ManualLyricsSearch(context) { _,_ ->
                JSONObject().put("ok",true).put("id","123").put("lrc",content).toString()
            }
            assertTrue(service.fetchCandidateLyrics(candidate,target,token()) is ManualLyricsFetchResult.Unavailable)
            assertTrue(
                runCatching {
                    service.apply(target,lyrics().copy(lineLrc=content),token(),service.protectedRevision(target))
                }.isFailure,
            )
            assertTrue(LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs)!!.contains("Existing lyrics"))
            assertNull(ManualLyricsSelectionStore.read(context,target))
        }
    }
    @Test fun realLyricsAndTranslationOnlyContentRemainApplicable() {
        val service=ManualLyricsSearch(context)
        for (result in listOf(
            lyrics().copy(lineLrc="[00:01.00]暂无歌词\n[00:02.00]Actual lyric"),
            lyrics().copy(lineLrc="[00:01.00]纯音乐，请欣赏"),
            lyrics().copy(lineLrc="",translatedLrc="[00:01.00]Translated lyric"),
        )) {
            assertTrue(service.apply(target,result,token(),null))
            assertNotNull(ManualLyricsSelectionStore.read(context,target))
        }
    }
    @Test fun emptyReasonCodesArePreservedAndUnknownCodesAreSafe() {
        for (reason in LyricsUnavailableReason.entries) {
            val service=ManualLyricsSearch(context) { _,_ ->
                """{"ok":true,"content_state":"empty","reason":"${reason.wireName}"}"""
            }
            val result=service.fetchCandidateLyrics(candidate,target,token())
            if (reason in setOf(LyricsUnavailableReason.SOURCE_EMPTY,LyricsUnavailableReason.INSTRUMENTAL)) {
                assertEquals("",(result as ManualLyricsFetchResult.Available).lyrics.lineLrc)
            } else assertEquals(ManualLyricsFetchResult.Unavailable(reason),result)
        }
        for (field in listOf("", ",\"reason\":\"future_reason\"")) {
            val service=ManualLyricsSearch(context) { _,_ -> """{"ok":true,"content_state":"empty"$field}""" }
            assertEquals(ManualLyricsFetchResult.Unavailable(LyricsUnavailableReason.UNKNOWN),service.fetchCandidateLyrics(candidate,target,token()))
        }
    }
    @Test fun malformedSpicyContentIsAnErrorButUnsupportedAndEmptyContentHaveReasons() {
        val spicy=candidate.copy(source=LyricsSearchSource.SPICY)
        fun fetch(body:String)=ManualLyricsSearch(context) { _,_ ->
            """{"ok":true,"track":{"id":"123"},"response":{"Status":200,"Body":$body}}"""
        }.fetchCandidateLyrics(spicy,target,token())
        assertEquals(
            ManualLyricsFetchResult.Unavailable(LyricsUnavailableReason.UNSUPPORTED_FORMAT),
            fetch("""{"id":"123","Type":"Future"}"""),
        )
        for (body in listOf(
            """{"id":"123","Type":"Line","Content":[]}""",
            """{"id":"123","Type":"Line","Content":[{"Type":"Instrumental"}]}""",
        )) assertEquals("",(fetch(body) as ManualLyricsFetchResult.Available).lyrics.lineLrc)
        for (content in listOf("{}", "[42]", "[{}]", "[{\"Type\":\"Vocal\"}]")) {
            val error=runCatching { fetch("""{"id":"123","Type":"Line","Content":$content}""") }.exceptionOrNull()
            assertEquals(LyricsLookupErrorType.ParseError,(error as LyricsLookupException).errorType)
        }
    }

    @Test fun pikasonicBlossomSpicyResultClearsOldLyricsAndSurvivesReload() {
        val blossom = SongIdentity("Blossom", "PIKASONIC", "Blossom", 180000)
        val songToken = LyricsLookupCancellationToken(blossom.storageKey(), 1)
        val trackId = "2OgQsOSI0UJKhAktzQ95MP"
        assertTrue(
            seedPlainLyrics(
                context, blossom.title, blossom.artist, blossom.durationMs,
                "[00:01.00]Old lyrics", blossom.album, LyricsStorage.PROVENANCE_DOWNLOADED, "old",
            ),
        )
        val service = ManualLyricsSearch(context) { raw, _ ->
            val request = JSONObject(raw)
            assertEquals("spicy", request.getString("provider"))
            when (request.getString("operation")) {
                "search" -> """{"ok":true,"candidates":[{"id":"$trackId","title":"Blossom","artist":"PIKASONIC","album":"Blossom","duration_ms":180000,"score":1.0}]}"""
                "fetch" -> {
                    assertEquals(trackId, request.getJSONObject("track").getString("id"))
                    """{"ok":true,"content_state":"empty","reason":"source_empty"}"""
                }
                else -> error("Unexpected operation")
            }
        }
        val candidate = service.searchCandidates(LyricsSearchSource.SPICY, blossom, songToken).single()
        assertEquals(trackId, candidate.id)
        assertEquals(blossom, candidate.song)
        assertEquals(1.0, candidate.score, 0.0)
        val preview = (service.fetchCandidateLyrics(candidate, blossom, songToken) as ManualLyricsFetchResult.Available).lyrics
        assertEquals("", preview.lineLrc)
        assertEquals("Blossom", preview.matchedTitle)
        assertNull(preview.manualUnavailableReason())
        assertTrue(LyricsStorage.readLyricsText(context, blossom.title, blossom.artist, blossom.durationMs)!!.contains("Old lyrics"))

        assertTrue(service.apply(blossom, preview, songToken, null))
        assertEquals("", LyricsStorage.readLyricsText(context, blossom.title, blossom.artist, blossom.durationMs))
        val current = LocalLyricsProvider.fetch(
            LyricsLookupRequest(
                context,
                blossom.title, blossom.artist, blossom.album, blossom.durationMs,
            ),
        ).getOrThrow()!!
        assertEquals("", current.lineLrc)
        assertTrue(current.wordByWordLines.isEmpty())
        assertTrue(current.selectedManually)
    }

    @Test fun spicyMissingCandidateAndErrorsDoNotClearOldLyrics() {
        saveLocal(LyricsStorage.PROVENANCE_DOWNLOADED)
        val spicy = candidate.copy(source = LyricsSearchSource.SPICY)
        val noCandidates = ManualLyricsSearch(context) { _, _ -> """{"ok":true,"candidates":[]}""" }
        assertTrue(noCandidates.searchCandidates(LyricsSearchSource.SPICY, target, token()).isEmpty())
        val unavailable = ManualLyricsSearch(context) { _, _ ->
            """{"ok":true,"content_state":"empty","reason":"unknown"}"""
        }
        assertEquals(
            ManualLyricsFetchResult.Unavailable(LyricsUnavailableReason.UNKNOWN),
            unavailable.fetchCandidateLyrics(spicy, target, token()),
        )
        for ((type, expected) in listOf(
            "NetworkError" to LyricsLookupErrorType.NetworkError,
            "RateLimited" to LyricsLookupErrorType.RateLimited,
            "ParseError" to LyricsLookupErrorType.ParseError,
        )) {
            val response = """{"ok":false,"error_type":"$type"}"""
            val service = ManualLyricsSearch(context) { _, _ -> response }
            val error = runCatching { service.fetchCandidateLyrics(spicy, target, token()) }.exceptionOrNull()
            assertEquals(expected, (error as LyricsLookupException).errorType)
            assertNull(ManualLyricsSelectionStore.read(context, target))
            assertTrue(LyricsStorage.readLyricsText(context, target.title, target.artist, target.durationMs)!!.contains("Existing lyrics"))
        }
    }

    private fun observeCommits(block: (List<Pair<LyricsChange, String?>>) -> Unit) {
        val changes = mutableListOf<Pair<LyricsChange, String?>>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val change = LyricsChangedBroadcast.readChange(intent) ?: return
                val committedLyrics = ManualLyricsSelectionStore.read(context, target)?.result?.lineLrc
                changes += change to committedLyrics
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, LyricsChangedBroadcast.lyricsChangedFilter(), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        try {
            block(changes)
        } finally {
            context.unregisterReceiver(receiver)
        }
    }

    @Test fun normalSpicyLyricsStillApply() {
        val spicy = candidate.copy(source = LyricsSearchSource.SPICY)
        val service = ManualLyricsSearch(context) { _, _ -> spicyFixture().replace("synthetic", spicy.id) }
        val preview = (service.fetchCandidateLyrics(spicy, target, token()) as ManualLyricsFetchResult.Available).lyrics
        assertEquals("[00:01.001]Hello world", preview.lineLrc)
        val revision = LyricsStorage.currentRevision()
        assertTrue(service.apply(target, preview, token(), null))
        assertEquals(1L, LyricsStorage.currentRevision() - revision)
        assertEquals(preview.lineLrc, ManualLyricsSelectionStore.read(context, target)!!.result.lineLrc)
    }

    @Test fun selectedSpicyLyricsAreOnlyUsedForTheChosenVersion() {
        val spicy = candidate.copy(source = LyricsSearchSource.SPICY)
        val service = ManualLyricsSearch(context) { _, _ -> spicyFixture().replace("synthetic", spicy.id) }
        val preview = (service.fetchCandidateLyrics(spicy, target, token()) as ManualLyricsFetchResult.Available).lyrics
        assertTrue(service.apply(target, preview, token(), null))

        val live = target.copy(album = "Live", durationMs = 320_000L)
        assertNull(
            LocalLyricsProvider.fetch(
                LyricsLookupRequest(
                    context, live.title, live.artist, live.album, live.durationMs,
                ),
            ).getOrThrow(),
        )
        val selected = LocalLyricsProvider.fetch(
            LyricsLookupRequest(
                context, target.title, target.artist, target.album, target.durationMs,
            ),
        ).getOrThrow()
        assertEquals(preview.lineLrc, selected?.lineLrc)
        assertTrue(selected?.selectedManually == true)
    }

    @Test fun manualSelectionsForDifferentVersionsSurviveReadingAndRemovingTheOther() {
        val live = target.copy(album = "Live", durationMs = 320_000L)
        val service = ManualLyricsSearch(context)
        assertTrue(service.apply(target, lyrics(), token(), null))
        val liveLyrics = lyrics().copy(lineLrc = "[00:02.00]Live lyrics")
        assertTrue(service.apply(live, liveLyrics, LyricsLookupCancellationToken(live.storageKey(), 1L), null))

        fun read(song: SongIdentity) = LocalLyricsProvider.fetch(
            LyricsLookupRequest(
                context, song.title, song.artist, song.album, song.durationMs,
            ),
        ).getOrThrow()

        assertEquals(lyrics().lineLrc, read(target)?.lineLrc)
        assertTrue(read(target)?.selectedManually == true)
        assertEquals(liveLyrics.lineLrc, read(live)?.lineLrc)
        assertTrue(read(live)?.selectedManually == true)

        assertEquals(LyricsStorage.DeleteLocalLyricsItemResult.Deleted(live), LyricsStorage.deleteLocalLyrics(context, live))
        assertNull(read(live))
        assertEquals(lyrics().lineLrc, read(target)?.lineLrc)
        assertTrue(read(target)?.selectedManually == true)
    }

    @Test fun failedSpicySelectionDoesNotAdvanceTheCommittedRevision() = observeCommits { changes ->
        val spicy = candidate.copy(source = LyricsSearchSource.SPICY)
        val service = ManualLyricsSearch(context) { _, _ -> spicyFixture().replace("synthetic", spicy.id) }
        val preview = (service.fetchCandidateLyrics(spicy, target, token()) as ManualLyricsFetchResult.Available).lyrics
        val revision = LyricsStorage.currentRevision()
        ManualLyricsSelectionStore.beforeCommitStep = { if (it == "selection") error("Selection write failed") }
        try {
            assertTrue(runCatching { service.apply(target, preview, token(), null) }.isFailure)
            ShadowLooper.idleMainLooper()
            assertTrue(changes.isEmpty())
            assertEquals(revision, LyricsStorage.currentRevision())
            assertNull(ManualLyricsSelectionStore.read(context, target))
            assertTrue(SpicyLyricsCache.forContext(context).list().isEmpty())
        } finally {
            ManualLyricsSelectionStore.beforeCommitStep = null
        }
    }

    @Test fun numericNativeIdsUseTheSerializedValueAndRejectAnotherRecording() {
        val payload = """{"ok":true,"id":1.0,"lrc":"[00:01.00]Line","translated_lrc":null}"""
        val serializedId = JSONObject(JSONObject(payload).toString()).getString("id")
        for (source in listOf(LyricsSearchSource.NETEASE, LyricsSearchSource.LRCLIB, LyricsSearchSource.MUSIXMATCH)) {
            val selected = candidate.copy(source = source, id = serializedId)
            val service = ManualLyricsSearch(context) { _, _ -> payload }
            val found = service.fetchCandidateLyrics(selected, target, token()) as ManualLyricsFetchResult.Available
            assertEquals("[00:01.00]Line", found.lyrics.lineLrc)
            assertNull(found.lyrics.translatedLrc)
            val wrong = if (serializedId == "1") "1.0" else "1"
            val failure = runCatching {
                service.fetchCandidateLyrics(selected.copy(id = wrong), target, token())
            }.exceptionOrNull()
            assertEquals(LyricsLookupErrorType.ParseError, (failure as LyricsLookupException).errorType)
        }
    }

    @Test fun spicyPreviewKeepsCanonicalPendingBytesAndNumericText() {
        val raw = spicyFixture("Line").replace("\"Hello world\"", "1.0")
        val serialized = JSONObject(raw).toString()
        val selected = candidate.copy(source = LyricsSearchSource.SPICY, id = "synthetic")
        val service = ManualLyricsSearch(context) { _, _ -> raw }
        val preview = service.fetchCandidateLyrics(selected, target, token()) as ManualLyricsFetchResult.Available
        val pending = requireNotNull(preview.lyrics.pendingSpicyLyrics)
        assertEquals(serialized, pending.raw)
        assertEquals("manual:synthetic", pending.searchKey)
        val expectedText = JSONObject(serialized).getJSONObject("response").getJSONObject("Body")
            .getJSONArray("Content").getJSONObject(0).getString("Text")
        assertEquals(expectedText, preview.lyrics.lineLrc.substringAfter(']').trim())
        assertNull(ManualLyricsSelectionStore.read(context, target))
    }

    @Test fun wordRowsKeepSerializedTokenTextAndReportErrorsInProviderOrder() {
        fun version(lines: String, kind: String = "word") = """
            {"id":"123","provider":"netease","kind":"$kind","lrc":"[00:01.00]One",
             "translated_lrc":null,"track":{"id":"123","title":"Alias","artist":"Artist",
             "album":"Album","duration_ms":200000},"lines":$lines}
        """.trimIndent()
        fun parse(rows: String, partial: String = "null") = parseManualWordVersions(
            JSONObject("""{"versions":[$rows],"partial_error":$partial}"""), ManualWordSource.NETEASE, candidate,
        )
        val lines = """[{"startMs":1000,"endMs":2000,"text":"One","tokens":[{"text":1.0,"startMs":1000,"endMs":2000}]}]"""
        val valid = version(lines)
        val invalid = version("[null,42,{}]")
        val mixed = parse("$invalid,$valid", "\"NetworkError\"")
        val lyrics = mixed.versions.single().lyrics
        val canonical = WordByWordLyricsJsonCodec.parseWordByWordLinesJson(org.json.JSONArray(lines).toString())
        assertEquals(canonical, lyrics.wordByWordLines)
        assertTrue(lyrics.wordByWordLines.single().segments.isNotEmpty())
        assertNull(lyrics.translatedLrc)
        assertEquals(LyricsLookupErrorType.NetworkError, (mixed.partialError as LyricsLookupException).errorType)
        assertEquals(LyricsLookupErrorType.ParseError, (parse("$valid,$invalid").partialError as LyricsLookupException).errorType)
        val failure = runCatching { parse(invalid, "\"NetworkError\"") }.exceptionOrNull()
        assertEquals(LyricsLookupErrorType.ParseError, (failure as LyricsLookupException).errorType)
        assertTrue(parse(version("[null,42,{}]", "line")).versions.single().lyrics.wordByWordLines.isEmpty())
        assertTrue(WordByWordLyricsJsonCodec.parseWordByWordLinesJson("[{").isEmpty())
    }

    @Test fun largeManualWordPreviewRetainsEverySegmentAndTranslation() {
        val rows = (1..200).joinToString(",") { i ->
            val start = i * 1000
            val end = start + 900
            """{"startMs":$start,"endMs":$end,"text":"Line $i","translatedText":"行$i",
                "tokens":[{"text":"Line ","startMs":$start,"endMs":${start + 500}},
                {"text":"$i","startMs":${start + 500},"endMs":$end}]}"""
        }
        val raw = """{"ok":true,"versions":[{"provider":"qq","id":"123","lrc":"[00:01.00]Line 1",
            "track":{"id":"123","title":"Alias","artist":"Artist","album":"Album","duration_ms":200000},
            "lines":[$rows]}]}"""
        val recording = ManualWordRecording(ManualWordSource.QQ, "123", candidate.song)
        val service = ManualLyricsSearch(context) { _, _ -> raw }
        val details = service.loadWordRecordingDetails(recording, token())
        assertNull(details.partialError)
        val actual = details.versions.single().lyrics.wordByWordLines
        assertEquals(200, actual.size)
        assertEquals(WordByWordLyricsJsonCodec.parseWordByWordLinesJson("[$rows]"), actual)
        assertEquals("Line ", actual.last().segments.first().text)
        assertEquals("行200", actual.last().translatedText)
    }
}
