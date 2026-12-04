package dev.orgagenda.core

import java.net.URLDecoder

data class ReaderBlock(
    val first: Int,
    val last: Int,
    val metadata: String? = null,
    val literal: Boolean = false,
)

data class Location(val path: String, val line: Int)

private val drawer = Regex("""^\s*:([\w-]+):\s*$""")
private val planning =
    Regex("""^\s*(?:SCHEDULED|DEADLINE|CLOSED):\s*[<\[].*""", RegexOption.IGNORE_CASE)
private val keyword = Regex("""^\s*#\+[\w-]+:.*""", RegexOption.IGNORE_CASE)
private val clockLine = Regex("""^\s*CLOCK:\s*\[.*""", RegexOption.IGNORE_CASE)
private val headingStart = Regex("""^\*+\s.*""")
private val begin = Regex("""^\s*#\+BEGIN_(\w+)\b.*""", RegexOption.IGNORE_CASE)
val orgLink = Regex("""\[\[([^]\n]+)](?:\[([^]\n]*)])?]""")

fun readerBlocks(lines: List<String>): List<ReaderBlock> = buildList {
    var i = 0
    while (i < lines.size) {
        val first = i
        val line = lines[i++]
        val block = begin.matchEntire(line)?.groupValues?.get(1)
        val name = drawer.matchEntire(line)?.groupValues?.get(1)
        var label: String? = null
        when {
            block != null -> {
                while (i < lines.size && !lines[i++].trim().equals("#+END_" + block, true)) {}
            }
            name != null && !name.equals("END", true) -> {
                var end = i
                while (
                    end < lines.size &&
                        !lines[end].trim().equals(":END:", true) &&
                        !headingStart.matches(lines[end])
                ) end++
                if (end < lines.size && lines[end].trim().equals(":END:", true)) {
                    label = name
                    i = end + 1
                }
            }
            keyword.matches(line) -> {
                label = "文件信息"
                while (i < lines.size && keyword.matches(lines[i])) i++
            }
            clockLine.matches(line) -> {
                label = "计时记录"
                while (i < lines.size && clockLine.matches(lines[i])) i++
            }
            planning.matches(line) -> {
                label = "计划与日期"
                while (i < lines.size && planning.matches(lines[i])) i++
            }
        }
        add(ReaderBlock(first + 1, i, label, block != null))
    }
}

private fun decoded(text: String) =
    runCatching { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)

private fun documentProperty(doc: Document, key: String, value: String): Int? {
    val entry = doc.entries.firstOrNull { it.level > 0 && it.props[key] == value }
    if (entry != null) return entry.line
    val preamble = doc.raw.lineSequence().takeWhile { !headingStart.matches(it) }.toList()
    val property = Regex("""^\s*:$key:\s*(.*?)\s*$""", RegexOption.IGNORE_CASE)
    for (block in readerBlocks(preamble)) {
        if (
            block.metadata.equals("PROPERTIES", true) &&
                (block.first until block.last).any {
                    property.matchEntire(preamble[it])?.groupValues?.get(1) == value
                }
        )
            return 1
    }
    return null
}

fun resolveOrgLink(docs: List<Document>, source: Document, target: String): Location? {
    if (target.startsWith("id:", true)) {
        val id = target.substringAfter(':')
        return docs.firstNotNullOfOrNull { doc ->
            documentProperty(doc, "ID", id)?.let { Location(doc.path, it) }
        }
    }
    val fileLink = target.startsWith("file:", true)
    val spec = if (fileLink) target.substringAfter(':') else target
    val local = spec.startsWith('#') || spec.startsWith('*')
    val path = if (local) "" else decoded(spec.substringBefore("::"))
    val anchor = if (local) spec else decoded(spec.substringAfter("::", ""))
    val doc =
        if (path.isEmpty()) source
        else {
            if (path.startsWith('~') || Regex("""^\w+:""").containsMatchIn(path)) return null
            val parts = mutableListOf<String>()
            if (!path.startsWith('/')) parts.addAll(source.path.split('/').dropLast(1))
            for (part in path.split('/')) when (part) {
                "",
                "." -> Unit
                ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.lastIndex)
                else -> parts.add(part)
            }
            docs.firstOrNull { it.path == parts.joinToString("/") } ?: return null
        }
    val line =
        when {
            anchor.isEmpty() -> 1
            anchor.startsWith('#') -> documentProperty(doc, "CUSTOM_ID", anchor.drop(1))
            anchor.startsWith('*') ->
                doc.entries
                    .firstOrNull { it.level > 0 && it.title == anchor.trimStart('*').trim() }
                    ?.line
            anchor.toIntOrNull() != null ->
                anchor.toInt().takeIf { it in 1..doc.raw.lineSequence().count() }
            else ->
                doc.raw
                    .lineSequence()
                    .indexOfFirst { it.contains(anchor) }
                    .takeIf { it >= 0 }
                    ?.plus(1)
        }
    return line?.let { Location(doc.path, it) }
}
