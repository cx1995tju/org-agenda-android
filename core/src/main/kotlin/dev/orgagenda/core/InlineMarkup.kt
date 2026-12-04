package dev.orgagenda.core

data class InlineRun(
    val text: String,
    val marks: Set<Char> = emptySet(),
    val target: String? = null,
    val anchor: String? = null,
    val formula: OrgFormula? = null,
)

private fun Char.isCjk() = this.code in 0x2e80..0x9fff || this.code in 0xf900..0xfaff

private fun boundary(char: Char?) =
    char == null ||
        char.isWhitespace() ||
        char.isCjk() ||
        char in "()[]{}<>\"'.,:;!?—–，。！？、：；“”‘’*_/+~="

/** Parse one displayed line. Code and verbatim text keep all of their contents literal. */
fun inlineMarkup(text: String, math: Boolean = false): List<InlineRun> = buildList {
    fun parse(from: Int, until: Int, marks: Set<Char>, target: String?) {
        var plain = from
        var i = from
        fun flush(end: Int) {
            if (end > plain) add(InlineRun(text.substring(plain, end), marks, target))
        }
        while (i < until) {
            if (math && (text[i] == '\\' || text[i] == '$')) {
                val formula = formulaAt(text, i, until)
                if (formula != null) {
                    flush(i)
                    add(InlineRun(formula.source, marks, target, formula = formula))
                    i += formula.source.length
                    plain = i
                    continue
                }
            }
            if (text.startsWith("[[", i) && target == null) {
                val link = orgLink.matchAt(text, i)
                if (link != null && link.range.last < until) {
                    flush(i)
                    val address = link.groupValues[1]
                    val label = link.groups[2]
                    if (label == null || label.value.isEmpty())
                        add(InlineRun(address, marks, address))
                    else parse(label.range.first, label.range.last + 1, marks, address)
                    i = link.range.last + 1
                    plain = i
                    continue
                }
            }
            if (
                target == null &&
                    text.startsWith("<<", i) &&
                    text.getOrNull(i + 2) != '<' &&
                    text.getOrNull(i - 1) != '<'
            ) {
                val end = text.indexOf(">>", i + 2)
                if (end in i + 3 until until - 1) {
                    val name = text.substring(i + 2, end)
                    if (name.isNotBlank() && !name.contains('<') && !name.contains('>')) {
                        flush(i)
                        add(InlineRun(name, marks, anchor = name))
                        i = end + 2
                        plain = i
                        continue
                    }
                }
            }
            if (target == null && text[i].equals('h', true)) {
                val url = bareWebLink(text, i, until)
                if (url != null) {
                    flush(i)
                    add(InlineRun(url, marks, url))
                    i += url.length
                    plain = i
                    continue
                }
            }
            val ch = text[i]
            if (ch !in "+*/_~=" || ch in marks || (i > from && !boundary(text[i - 1]))) {
                i++
                continue
            }
            val delimiter = if (ch == '+' && text.startsWith("++", i)) "++" else ch.toString()
            val inner = i + delimiter.length
            if (inner >= until || text[inner].isWhitespace() || text[inner] == ch) {
                i = inner
                continue
            }
            var close = text.indexOf(delimiter, inner)
            while (close >= inner && close + delimiter.length <= until) {
                val after = close + delimiter.length
                if (
                    close > inner &&
                        !text[close - 1].isWhitespace() &&
                        (after == until || boundary(text[after])) &&
                        text.getOrNull(after) != ch
                )
                    break
                close = text.indexOf(delimiter, after)
            }
            if (close < inner || close + delimiter.length > until) {
                i = inner
                continue
            }
            flush(i)
            if (ch == '~' || ch == '=')
                add(InlineRun(text.substring(inner, close), marks + ch, target))
            else parse(inner, close, marks + ch, target)
            i = close + delimiter.length
            plain = i
        }
        flush(until)
    }
    parse(0, text.length, emptySet(), null)
}
