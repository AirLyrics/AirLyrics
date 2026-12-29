package com.andsi.airlyrics.benchmark

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.os.Bundle
import android.os.Process
import android.os.SystemClock.elapsedRealtimeNanos
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.importer.BatchLyricsMatcher
import com.andsi.airlyrics.lyrics.importer.BatchLyricsMatcher.Document
import com.andsi.airlyrics.lyrics.importer.BatchLyricsMatcher.Match
import com.andsi.airlyrics.lyrics.importer.BatchLyricsMatcher.Problem
import com.andsi.airlyrics.lyrics.importer.BatchLyricsMatcher.Target
import com.andsi.airlyrics.lyrics.parser.LrcParser
import com.andsi.airlyrics.lyrics.providers.LyricsNativeCancellation
import com.andsi.airlyrics.lyrics.providers.LyricsNativeLibrary
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

class LyricsBenchmark : Instrumentation() {
    // Application.onCreate schedules background work that could race the first load.
    override fun callApplicationOnCreate(app: Application) = start()

    override fun onStart() {
        val report = JSONObject().put("pid", Process.myPid())
        val code = try {
            report.put("stage", "mapsBefore")
            val before = executableMappings(targetContext)
            report.put("stage", "load")
            val loadStart = elapsedRealtimeNanos()
            LyricsNativeLibrary.ensureLoaded()
            val loadEnd = elapsedRealtimeNanos()
            report.put("loadNs", interval(loadStart, loadEnd))
            report.put("stage", "mapsAfter")
            val after = executableMappings(targetContext)
            verifyLoad(targetContext, before, after, report)

            report.put("stage", "clearLookup").put("loadCalls", 1)
            val callStart = elapsedRealtimeNanos()
            LyricsNativeCancellation.clearLookup(1L)
            val callEnd = elapsedRealtimeNanos()
            report.put("firstClearLookupNs", interval(callStart, callEnd)).put("clearLookupCalls", 1)
            measureParser(report)
            measureMatcher(report)
            report.put("stage", "rss")
            val peak = File("/proc/self/status").useLines { lines ->
                lines.first { it.startsWith("VmHWM:") }.substringAfter(':').trim().substringBefore(' ').toLong()
            }
            check(peak > 0)
            report.put("vmHwmKiB", peak).put("stage", "ok")
            Activity.RESULT_OK
        } catch (failure: Throwable) {
            report.put("error", failure.javaClass.name)
            if (failure is IllegalStateException) report.put("reason", failure.message?.take(120))
            Activity.RESULT_CANCELED
        }
        finish(code, Bundle().apply { putString("benchmark", report.toString()) })
    }
}

private fun interval(start: Long, end: Long): JSONArray {
    check(end > start) { "Invalid clock interval" }
    return JSONArray().put(start).put(end).put(end - start)
}

private fun measureParser(report: JSONObject) {
    val input = """
        [00:20.00]second
        [00:10.00][00:12.50]shared
        [00:05.25]first
    """.trimIndent()
    val runs = JSONArray()
    report.put("parseNs", runs).put("inputLines", 3)
    repeat(11) { index ->
        report.put("stage", "parse:$index")
        val start = elapsedRealtimeNanos()
        val lines = LrcParser.parse(input)
        val end = elapsedRealtimeNanos()
        val result = lines.joinToString("|") { "${it.timeMs}:${it.text}" }
        check(result == "5250:first|10000:shared|12500:shared|20000:second") { "Unexpected parsed lines" }
        report.put("parseVerified", index + 1).put("parsed", result)
        if (index > 0) runs.put(interval(start, end))
    }
}

private fun measureMatcher(report: JSONObject) {
    val targets = listOf(
        Target("one", SongIdentity("Song One", "Artist", durationMs = 180_000)),
        Target("two", SongIdentity("Song Two", "Artist", durationMs = 180_000)),
    )
    val docs = listOf(
        Document("unrelated.lrc", "  SONG ONE ", "artist"),
        Document("Artist - Song Two.lrc"),
        Document("not selected.lrc"),
    )
    val reverse = listOf(Document("Song Two - Artist.ttml"))
    val expected = listOf(Match(targets[0]), Match(targets[1]), Match(problem = Problem.NO_MATCH))
    val runs = JSONArray()
    report.put("matchNs", runs)
    repeat(11) { index ->
        report.put("stage", "match:$index")
        val start = elapsedRealtimeNanos()
        val forward = BatchLyricsMatcher.match(docs, targets)
        val backward = BatchLyricsMatcher.match(reverse, targets)
        val end = elapsedRealtimeNanos()
        check(forward == expected && backward.singleOrNull() == Match(targets[1])) { "Unexpected matches" }
        report.put("matchVerified", index + 1)
        report.put("matched", (forward + backward).joinToString("|") { it.target?.key ?: "NO_MATCH" })
        if (index > 0) runs.put(interval(start, end))
    }
    report.put("warmupsEach", 1).put("parseCalls", 11).put("matchCalls", 22)
    report.put("docsPerPair", 4).put("targets", targets.size)
}
