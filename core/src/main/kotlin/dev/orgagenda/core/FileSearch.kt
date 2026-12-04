package dev.orgagenda.core

private data class FileMatch(val path: String, val rank: Int, val gaps: Int)

private val whitespace = Regex("""\s+""")

/** The number of skipped characters in an ordered match, or null if a character is missing. */
private fun subsequenceGaps(text: String, term: String): Int? {
    var end = -1
    for (ch in term) {
        end = text.indexOf(ch, end + 1)
        if (end < 0) return null
    }
    var start = end
    for (i in term.lastIndex - 1 downTo 0) start = text.lastIndexOf(term[i], start - 1)
    return end - start + 1 - term.length
}

fun searchFilePaths(paths: Sequence<String>, query: String): List<String> {
    val normalized = query.trim().lowercase()
    if (normalized.isEmpty()) return emptyList()
    val terms = normalized.split(whitespace).distinct()
    return paths
        .mapNotNull { path ->
            val full = path.lowercase()
            val name = full.substringAfterLast('/')
            if (normalized == name || normalized == full) return@mapNotNull FileMatch(path, 0, 0)
            var rank = 0
            var gaps = 0
            for (term in terms) {
                rank +=
                    when {
                        name == term -> 1
                        name.startsWith(term) -> 2
                        term in name -> 3
                        term in full -> 4
                        else -> {
                            val inName = subsequenceGaps(name, term)
                            gaps += inName ?: subsequenceGaps(full, term) ?: return@mapNotNull null
                            if (inName != null) 5 else 6
                        }
                    }
            }
            FileMatch(path, rank, gaps)
        }
        .sortedWith(
            compareBy(FileMatch::rank, FileMatch::gaps, { it.path.length }, FileMatch::path)
        )
        .map(FileMatch::path)
        .toList()
}
