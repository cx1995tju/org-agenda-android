package dev.orgagenda.core

data class OrgFormula(val source: String, val tex: String, val display: Boolean)

private val environment = Regex("""\\begin\{([A-Za-z]+\*?)\}""")

internal fun mathDelimiters(text: String, at: Int): Pair<String, String>? =
    when {
        text.startsWith("\\(", at) -> "\\(" to "\\)"
        text.startsWith("\\[", at) -> "\\[" to "\\]"
        text.startsWith("$$", at) -> "$$" to "$$"
        text.startsWith("$", at) -> "$" to "$"
        else ->
            environment.matchAt(text, at)?.let { it.value to "\\end{" + it.groupValues[1] + "}" }
    }

internal fun formulaAt(text: String, at: Int, until: Int): OrgFormula? {
    var before = at
    while (before > 0 && text[before - 1] == '\\') before--
    if ((at - before) % 2 != 0) return null
    val (open, close) = mathDelimiters(text, at) ?: return null
    val first = at + open.length
    if (first >= until || (open == "$" && text[first].isWhitespace())) return null
    var end = text.indexOf(close, first)
    while (end >= first && end + close.length <= until) {
        var slash = end
        while (slash > first && text[slash - 1] == '\\') slash--
        if ((end - slash) % 2 == 0) break
        end = text.indexOf(close, end + close.length)
    }
    if (end <= first || end + close.length > until) return null
    val after = end + close.length
    if (
        open == "$" &&
            (text[end - 1].isWhitespace() ||
                (after < until &&
                    (text[after].isLetterOrDigit() && text[after].code < 128 ||
                        text[after] == '-')))
    )
        return null
    val raw = text.substring(at, after)
    return OrgFormula(
        raw,
        if (open.startsWith("\\begin")) raw else text.substring(first, end),
        open != "$" && open != "\\(",
    )
}
