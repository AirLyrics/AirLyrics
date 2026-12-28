package com.andsi.airlyrics.lyrics.importer

import com.andsi.airlyrics.core.model.SongIdentity

internal object BatchLyricsMatcher {
    data class Target(val key: String, val song: SongIdentity)
    data class Document(val name: String, val title: String = "", val artist: String = "", val targetKey: String = "")
    enum class Problem { NO_MATCH, AMBIGUOUS, DUPLICATE }
    data class Match(val target: Target? = null, val problem: Problem? = null)

    fun match(documents: List<Document>, targets: List<Target>): List<Match> {
        val eligible = linkedMapOf<String, Target>()
        for (target in targets) {
            if (target.song.title.isNotBlank()) eligible.getOrPut(target.key) { target }
        }
        if (documents.size == 1 && eligible.size == 1 && documents.single().targetKey.isBlank()) {
            return listOf(Match(eligible.values.first()))
        }
        val names = NameIndex(documents, eligible.values)
        val matches = documents.map { document ->
            if (document.targetKey.isBlank()) names.match(document)
            else eligible[document.targetKey]?.let { Match(it) } ?: Match(problem = Problem.NO_MATCH)
        }
        val duplicates = matches.mapNotNull { it.target?.key }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        return matches.map { if (it.target?.key in duplicates) Match(problem = Problem.DUPLICATE) else it }
    }

    private class NameIndex(documents: List<Document>, targets: Collection<Target>) {
        private val byName = mutableMapOf<String, MutableList<PreparedTarget>>()

        init {
            for (document in documents) {
                if (document.targetKey.isBlank()) byName.getOrPut(document.nameForMatch(normalize(document.title))) { mutableListOf() }
            }
            if (byName.isNotEmpty()) index(targets)
        }

        private fun index(targets: Collection<Target>) {
            for (target in targets) {
                val candidate = PreparedTarget(target)
                val title = candidate.title
                val artist = candidate.artist
                byName[title]?.add(candidate)
                if (artist.isBlank()) continue
                val artistFirst = "$artist - $title"
                val titleFirst = "$title - $artist"
                byName[artistFirst]?.add(candidate)
                if (titleFirst != artistFirst) byName[titleFirst]?.add(candidate)
            }
        }

        private fun Document.nameForMatch(normalizedTitle: String) = normalizedTitle.ifBlank { normalize(name.substringBeforeLast('.')) }

        fun match(document: Document): Match {
            val title = normalize(document.title)
            val artist = normalize(document.artist)
            val name = document.nameForMatch(title)
            var found: Target? = null
            for (candidate in byName[name].orEmpty()) {
                if (title.isNotBlank() && title != candidate.title) continue
                if (artist.isNotBlank() && artist != candidate.artist) continue
                if (found != null) return Match(problem = Problem.AMBIGUOUS)
                found = candidate.target
            }
            return if (found == null) Match(problem = Problem.NO_MATCH) else Match(found)
        }
    }

    private class PreparedTarget(val target: Target) {
        val title = normalize(target.song.title)
        val artist = normalize(target.song.artist)
    }

    private fun normalize(text: String) = SongIdentity.normalizeText(text)
}
