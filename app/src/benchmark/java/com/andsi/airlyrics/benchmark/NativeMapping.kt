package com.andsi.airlyrics.benchmark

import android.content.Context
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject

private const val LIBRARY = "lib/arm64-v8a/libairlyrics_lyrics.so"

internal fun executableMappings(context: Context): List<LongRange> {
    val apk = context.applicationInfo.sourceDir
    val inode = Os.stat(apk).st_ino
    val columns = Regex("\\s+")
    return File("/proc/self/maps").useLines { lines ->
        lines.mapNotNull { line ->
            val fields = line.split(columns, limit = 6)
            if ('x' !in fields[1] || fields.size != 6) return@mapNotNull null
            check(!fields[5].endsWith("/libairlyrics_lyrics.so") || fields[5] == "$apk!/$LIBRARY") {
                "Unexpected standalone native mapping"
            }
            if (fields[4].toLong() != inode || (fields[5] != apk && fields[5] != "$apk!/$LIBRARY")) {
                return@mapNotNull null
            }
            val start = fields[2].toLong(16)
            val length = fields[0].substringAfter('-').toLong(16) - fields[0].substringBefore('-').toLong(16)
            start until (start + length)
        }.toList()
    }
}

internal fun verifyLoad(context: Context, before: List<LongRange>, after: List<LongRange>, report: JSONObject) {
    // The linker maps pages of base.apk directly. Resolve the ELF only after both probes to avoid warming it.
    val zipOffset = context.assets.openNonAssetFd(LIBRARY).use { it.startOffset }
    val page = Os.sysconf(OsConstants._SC_PAGESIZE)
    check(page > 0 && zipOffset > 0 && zipOffset % page == 0L) { "Invalid APK alignment" }
    val segment = RandomAccessFile(context.applicationInfo.sourceDir, "r").use { apk ->
        val header = apk.readHeader(zipOffset)
        check(header.getInt(0) == 0x464c457f && header.get(4).toInt() == 2 && header.get(5).toInt() == 1) {
            "Expected little-endian ELF64"
        }
        val table = zipOffset + header.getLong(32)
        val stride = header.getShort(54).toInt()
        val count = header.getShort(56).toInt()
        (0 until count).map { apk.readHeader(table + it * stride) }.single {
            it.getInt(0) == 1 && (it.getInt(4) and 1) != 0
        }
    }
    val offset = zipOffset + segment.getLong(8)
    val size = segment.getLong(32)
    val start = offset / page * page
    val end = (offset + size + page - 1) / page * page
    val prior = before.count { it.first < end && it.last >= start }
    val loaded = after.count { it.first == start && it.last == end - 1 }
    report.put("pageBytes", page).put("zipOffset", zipOffset)
    report.put("execStart", start).put("execEnd", end).put("before", prior).put("after", loaded)
    check(size > 0 && prior == 0 && loaded == 1) { "Cannot prove first executable mapping" }
}

private fun RandomAccessFile.readHeader(offset: Long): ByteBuffer {
    seek(offset)
    return ByteBuffer.wrap(ByteArray(64).also { readFully(it) }).order(ByteOrder.LITTLE_ENDIAN)
}
