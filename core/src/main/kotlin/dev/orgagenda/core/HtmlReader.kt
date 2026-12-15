package dev.orgagenda.core

import java.net.URLEncoder

private fun escapeHtml(text: String) =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

private fun query(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

private val mermaidBegin =
    Regex("""^\s*#\+begin_(?:src\s+mermaid|mermaid)(?:\s+.*)?$""", RegexOption.IGNORE_CASE)

private val htmlMarks =
    mapOf('*' to "strong", '/' to "em", '+' to "del", '_' to "u", '~' to "code", '=' to "code")

private fun htmlInline(
    text: String,
    path: String,
    resourceRoot: String,
    linkUrl: (String) -> String,
): String = buildString {
    for (run in inlineMarkup(text, math = true)) {
        val formula = run.formula
        var content = escapeHtml(run.text)
        if (formula != null) {
            val kind = if (formula.display) "display" else "inline"
            content =
                "<span class=\"math $kind\" data-tex=\"" +
                    escapeHtml(formula.tex) +
                    "\">$content</span>"
        } else {
            for ((mark, tag) in htmlMarks) if (mark in run.marks) content = "<$tag>$content</$tag>"
        }
        val link = run.target
        if (link != null) {
            val img = imageAddress(path, link)
            if (img != null) {
                val src =
                    if (webUri(img) != null) escapeHtml(img)
                    else resourceRoot + "image?path=" + query(img)
                content = "<img src=\"$src\" alt=\"" + escapeHtml(run.text) + "\">"
            }
            content = "<a href=\"" + escapeHtml(linkUrl(link)) + "\">$content</a>"
        }
        append(content)
    }
}

/**
 * HTML is generated from parsed Org text. Only the packaged renderer supplies executable content.
 */
fun readerHtml(
    doc: Document,
    resourceRoot: String = "/",
    linkUrl: (String) -> String = { "/follow?target=" + query(it) },
): String = buildString {
    val lines = doc.raw.lines()
    val blocks = readerBlocks(lines)
    val byFirst = blocks.associateBy { it.first }
    val diagrams =
        blocks
            .filter { it.blockName != null && mermaidBegin.matches(lines[it.first - 1]) }
            .mapTo(mutableSetOf()) { it.first }
    val diagramScript =
        if (diagrams.isEmpty()) ""
        else """<script defer src="${resourceRoot}mermaid/mermaid.min.js"></script>"""
    val tables = readerTables(lines, blocks).associateBy { it.first }
    val lists = readerLists(lines, blocks)
    val headings = doc.entries.filter { it.level > 0 }.associateBy { it.line }
    fun inline(text: String) = htmlInline(text, doc.path, resourceRoot, linkUrl)
    fun line(n: Int) = "data-line=\"$n\""
    fun indent(column: Int?) =
        if (column == null || column == 0) ""
        else """ style="margin-inline-start:min(${column * 0.65}rem,42%)" """
    fun table(t: ReaderTable) {
        append("<div class=\"wide\"" + indent(lists.continuationColumns[t.first]) + "><table>")
        val header = t.rows.indexOfFirst { it.separator }
        for ((i, row) in t.rows.withIndex()) {
            if (row.separator) continue
            val tag = if (i < header) "th" else "td"
            append("<tr " + line(t.first + i) + ">")
            for (cell in row.cells) append("<$tag>" + inline(cell) + "</$tag>")
            append("</tr>")
        }
        append("</table></div>")
    }
    append(
        """
<!doctype html>
<html lang="zh"><head>
<meta charset="utf-8">
<title>${escapeHtml(doc.path)}</title>
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="no-referrer">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; font-src 'self'; img-src 'self' https: http:; base-uri 'none'; form-action 'none'">
<link rel="stylesheet" href="${resourceRoot}katex/katex.min.css">
<link rel="stylesheet" href="${resourceRoot}reader.css">
<script defer src="${resourceRoot}katex/katex.min.js"></script>
$diagramScript
<script defer src="${resourceRoot}reader.js"></script>
</head><body><main>
"""
    )
    var n = 1
    while (n <= lines.size) {
        val raw = lines[n - 1]
        val block = byFirst[n]
        val fold = block?.metadata ?: block?.blockName
        val heading = headings[n]
        val bullet = lists.bullets[n]
        val t = tables[n]
        val continuation = lists.continuationColumns[n]
        if (block != null && n in diagrams) {
            append(
                "<figure class=\"org-diagram\" " +
                    line(n) +
                    indent(continuation) +
                    "><div class=\"diagram-output wide\"></div>"
            )
            append("<details><summary>Mermaid 源码</summary><pre><code>")
            for (row in n + 1 until block.last) {
                if (row > n + 1) append('\n')
                append("<span " + line(row) + ">" + escapeHtml(lines[row - 1]) + "</span>")
            }
            append("</code></pre></details></figure>")
            n = block.last + 1
            continue
        }
        if (block != null && (fold != null || block.literal)) {
            append(
                "<details" +
                    indent(continuation) +
                    "><summary " +
                    line(n) +
                    ">" +
                    escapeHtml(fold ?: "原文") +
                    "</summary>"
            )
            var j = if (block.metadata != null || fold == null) n else n + 1
            val last = if (block.blockName != null) block.last - 1 else block.last
            while (j <= last) {
                val inside = tables[j]
                if (inside != null) {
                    table(inside)
                    j += inside.rows.size
                    continue
                }
                val attr = if (j == n) "" else line(j)
                val content = lists.blockText[j] ?: lines[j - 1]
                if (block.literal || block.metadata != null)
                    append("<pre $attr>" + escapeHtml(content) + "</pre>")
                else append("<div $attr>" + inline(content) + "</div>")
                j++
            }
            append("</details>")
            n = block.last + 1
            continue
        }
        if (t != null) {
            table(t)
            n += t.rows.size
            continue
        }
        if (heading != null) {
            val level = heading.level.coerceIn(1, 6)
            append(
                "<h$level " + line(n) + ">" + inline(raw.trimStart('*').trimStart()) + "</h$level>"
            )
        } else if (bullet != null) {
            val width = (bullet.bodyColumn - bullet.column) * 0.65
            append(
                """<div class="bullet" ${line(n)}${indent(bullet.column)}><span style="width:min(${width}rem,42%)">"""
            )
            append(escapeHtml(bullet.prefix) + "</span><div>")
            bullet.term?.let { append("<strong>" + inline(it) + "</strong> ") }
            append(inline(bullet.body) + "</div></div>")
        } else if (raw.isBlank()) append("<div class=\"gap\" " + line(n) + "></div>")
        else {
            val start = n
            var text = raw
            val trimmed = raw.trimStart()
            val delimiters = mathDelimiters(trimmed, 0)
            if (
                delimiters != null &&
                    delimiters.first !in listOf("$", "\\(") &&
                    !trimmed.substring(delimiters.first.length).contains(delimiters.second)
            ) {
                var end = n
                while (
                    end < lines.size &&
                        lines[end].isNotBlank() &&
                        byFirst[end + 1]?.let {
                            it.metadata != null || it.blockName != null || it.literal
                        } != true &&
                        end + 1 !in headings
                ) {
                    end++
                    if (lines[end - 1].contains(delimiters.second)) {
                        text = lines.subList(n - 1, end).joinToString("\n")
                        n = end
                        break
                    }
                }
            }
            if (continuation != null)
                append(
                    "<div " +
                        line(start) +
                        indent(continuation) +
                        ">" +
                        inline(text.trimStart()) +
                        "</div>"
                )
            else append("<span " + line(start) + ">" + inline(text) + "</span>\n")
        }
        n++
    }
    append("</main></body></html>")
}
