package com.andsi.airlyrics.media

import android.content.Context
import android.media.MediaMetadata
import com.andsi.airlyrics.core.prefs.prefs
import com.google.re2j.Pattern
import com.google.re2j.PatternSyntaxException

internal enum class SongField(val key: String) {
    TITLE(MediaMetadata.METADATA_KEY_TITLE),
    ARTIST(MediaMetadata.METADATA_KEY_ARTIST),
    ALBUM(MediaMetadata.METADATA_KEY_ALBUM)
}

internal class MediaRule private constructor(
    val field: SongField,
    val expression: String,
    val skipUnmatched: Boolean,
    private val pattern: Pattern,
) {
    fun extract(metadata: MediaMetadata?): MediaSongMetadata? {
        val input = metadata?.getString(field.key) ?: return null
        val match = pattern.matcher(input)
        if (!match.find()) return null
        val title = match.group("title")?.trim()
        val artist = match.group("artist")?.trim()
        if (title.isNullOrEmpty() || artist.isNullOrEmpty()) return null
        return MediaSongMetadata(title, artist)
    }

    companion object {
        const val EXAMPLE = """^(?<artist>.+?)\s+-\s+(?<title>.+)$"""

        fun compile(field: SongField, expression: String, skipUnmatched: Boolean = false): MediaRule? {
            if (expression.length > 512) return null
            val pattern = try {
                Pattern.compile(expression.replace("(?<artist>", "(?P<artist>").replace("(?<title>", "(?P<title>"))
            } catch (_: PatternSyntaxException) {
                return null
            }
            val groups = pattern.namedGroups()
            if ("artist" !in groups || "title" !in groups) return null
            return MediaRule(field, expression, skipUnmatched, pattern)
        }
    }
}

internal object MediaRules {
    private const val STORE = "media_rules"
    @Volatile private var rules = emptyMap<String, MediaRule>()
    private val listeners = mutableSetOf<() -> Unit>()

    operator fun get(packageName: String): MediaRule? = rules[packageName]

    fun load(context: Context) {
        val store = prefs(context, STORE)
        rules = buildMap {
            for (key in store.keys) {
                val parts = store.getString(key)?.split('\n', limit = 3) ?: continue
                if (parts.size != 3) continue
                val field = SongField.entries.firstOrNull { it.key == parts[0] } ?: continue
                // Older installations stored a permanent skip flag. Unmatched tracks now fall back after a delay.
                if (parts[1].toBooleanStrictOrNull() == null) continue
                MediaRule.compile(field, parts[2])?.let { put(key, it) }
            }
        }
    }

    fun save(context: Context, packageName: String, rule: MediaRule?) {
        val encoded = rule?.let {
            "${it.field.key}\n${it.skipUnmatched}\n${it.expression}"
        }
        prefs(context, STORE).setString(packageName, encoded)
        rules = if (rule == null) rules - packageName else rules + (packageName to rule)
        listeners.toList().forEach { it() }
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }
}
