package dev.orgagenda.core

import java.net.URLDecoder

data class ReaderBlock(
    val first: Int,
    val last: Int,
    val metadata: String? = null,
    val literal: Boolean = false,
    val blockName: String? = null,
)

data class Location(val path: String, val line: Int)

private val drawer = Regex("""^\s*:([\w-]+):\s*$""")
private val planning =
    Regex("""^\s*(?:SCHEDULED|DEADLINE|CLOSED):\s*[<\[].*""", RegexOption.IGNORE_CASE)
private val keyword = Regex("""^\s*#\+[\w-]+:.*""", RegexOption.IGNORE_CASE)
private val clockLine = Regex("""^\s*CLOCK:\s*\[.*""", RegexOption.IGNORE_CASE)
private val headingStart = Regex("""^\*+\s.*""")
private val begin = Regex("""^\s*#\+BEGIN_(\w+)\b.*""", RegexOption.IGNORE_CASE)
private val dynamicBegin = Regex("""^\s*#\+BEGIN:\s+(\S+).*""", RegexOption.IGNORE_CASE)
val orgLink = Regex("""\[\[([^]\n]+)](?:\[([^]\n]*)])?]""")

fun readerBlocks(lines: List<String>): List<ReaderBlock> = buildList {
    var i = 0
    while (i < lines.size) {
        val first = i
        val line = lines[i++]
        val block = begin.matchEntire(line)?.groupValues?.get(1)
        val dynamic = dynamicBegin.matchEntire(line)?.groupValues?.get(1)
        val name = drawer.matchEntire(line)?.groupValues?.get(1)
        var label: String? = null
        var blockName: String? = null
        var literal = false
        when {
            block != null || dynamic != null -> {
                val closing = if (dynamic != null) "#+END:" else "#+END_" + block
                while (i < lines.size && !lines[i].trim().equals(closing, true)) i++
                if (i < lines.size) {
                    i++
                    val language =
                        if (block.equals("src", true))
                            line
                                .trim()
                                .drop(("#+BEGIN_" + block).length)
                                .trim()
                                .substringBefore(' ')
                                .takeUnless { it.startsWith(':') }
                                .orEmpty()
                        else ""
                    blockName =
                        listOf((block ?: requireNotNull(dynamic)).uppercase(), language)
                            .filter(String::isNotBlank)
                            .joinToString(" · ")
                }
                literal = block?.lowercase() !in setOf("quote", "verse", "center")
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
        add(ReaderBlock(first + 1, i, label, literal, blockName))
    }
}

internal fun decoded(text: String) =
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
            if (!fileLink && "::" !in spec) {
                source.targets[path.removeSurrounding("<<", ">>")]?.let {
                    return Location(source.path, it)
                }
                source.entries
                    .firstOrNull { it.level > 0 && it.title == spec }
                    ?.let {
                        return Location(source.path, it.line)
                    }
            }
            val resolved = repositoryPath(source.path, path) ?: return null
            docs.firstOrNull { it.path == resolved } ?: return null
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
            anchor.removeSurrounding("<<", ">>") in doc.targets ->
                doc.targets[anchor.removeSurrounding("<<", ">>")]
            else ->
                doc.raw
                    .lineSequence()
                    .indexOfFirst { it.contains(anchor) }
                    .takeIf { it >= 0 }
                    ?.plus(1)
        }
    return line?.let { Location(doc.path, it) }
}
