package com.andsi.airlyrics.lyrics.importer

import com.andsi.airlyrics.core.model.SongIdentity

internal object BatchLyricsMatcher {
    data class Target(val key: String, val song: SongIdentity)
    data class Document(val name: String, val title: String = "", val artist: String = "", val targetKey: String = "")
    enum class Problem { NO_MATCH, AMBIGUOUS, DUPLICATE }
    data class Match(val target: Target? = null, val problem: Problem? = null)

    fun match(documents: List<Document>, targets: List<Target>): List<Match> {
        val eligible = targets.filter { it.song.title.isNotBlank() }.distinctBy { it.key }
        var prepared: List<PreparedTarget>? = null
        val matches = documents.map { document ->
            val candidates = if (document.targetKey.isNotBlank()) eligible.filter { it.key == document.targetKey }
            else if (documents.size == 1 && eligible.size == 1) eligible else {
                val title = normalize(document.title)
                val artist = normalize(document.artist)
                val stem = if (title.isBlank()) normalize(document.name.substringBeforeLast('.')) else null
                val names = prepared ?: eligible.map(::PreparedTarget).also { prepared = it }
                names.mapNotNull { candidate ->
                    if (candidate.matches(title, artist, stem)) candidate.target else null
                }
            }
            when (candidates.size) {
                0 -> Match(problem = Problem.NO_MATCH)
                1 -> Match(target = candidates.single())
                else -> Match(problem = Problem.AMBIGUOUS)
            }
        }
        val duplicates = matches.mapNotNull { it.target?.key }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        return matches.map { if (it.target?.key in duplicates) Match(problem = Problem.DUPLICATE) else it }
    }

    private class PreparedTarget(val target: Target) {
        private val title = normalize(target.song.title)
        private val artist = normalize(target.song.artist)
        private val artistFirst = if (artist.isBlank()) null else "$artist - $title"
        private val titleFirst = if (artist.isBlank()) null else "$title - $artist"

        fun matches(tagTitle: String, tagArtist: String, stem: String?): Boolean {
            if (tagArtist.isNotBlank() && tagArtist != artist) return false
            if (stem == null) return tagTitle == title
            return stem == title || stem == artistFirst || stem == titleFirst
        }
    }

    private fun normalize(text: String) = SongIdentity.normalizeText(text)
}
