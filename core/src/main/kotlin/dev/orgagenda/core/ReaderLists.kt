package dev.orgagenda.core

data class ListBullet(
    val prefix: String,
    val body: String,
    val term: String?,
    val depth: Int,
    val column: Int,
    val bodyColumn: Int,
)

data class ListGroup(val first: Int, val last: Int, val count: Int, val depth: Int)

data class ReaderLists(
    val bullets: Map<Int, ListBullet>,
    val groups: Map<Int, ListGroup>,
    val continuationColumns: Map<Int, Int>,
    val blockText: Map<Int, String>,
)

private val bullet = Regex("""^([ \t]*)([-+*]|\d+[.)])(?:([ \t]+)(.*)|$)""")
private val check = Regex("""^\[([ xX-])]($|\s+)(.*)""")
private val descriptionSeparator = Regex("""\s+::(?:\s+|$)""")

private fun indentation(line: String, start: Int = 0): Int {
    var column = start
    for (ch in line) when (ch) {
        ' ' -> column++
        '\t' -> column += 8 - column % 8
        else -> break
    }
    return column
}

fun readerLists(lines: List<String>, blocks: List<ReaderBlock>): ReaderLists {
    data class Open(
        val first: Int,
        val indent: Int,
        val ordered: Boolean,
        var last: Int,
        var count: Int = 0,
        var bodyColumn: Int = 0,
    )
    val stack = mutableListOf<Open>()
    val bullets = mutableMapOf<Int, ListBullet>()
    val groups = mutableMapOf<Int, ListGroup>()
    val continuation = mutableMapOf<Int, Int>()
    val blockText = mutableMapOf<Int, String>()
    fun finish() {
        val group = stack.removeAt(stack.lastIndex)
        groups[group.first] = ListGroup(group.first, group.last, group.count, stack.size)
    }
    var blank = false
    for (block in blocks) {
        val number = block.first
        val line = lines[number - 1]
        if (line.isBlank()) {
            if (blank) while (stack.isNotEmpty()) finish()
            blank = true
            continue
        }
        blank = false
        val indent = indentation(line)
        val item =
            if (block.metadata == null && block.blockName == null) bullet.matchEntire(line)
            else null
        val marker = item?.groupValues?.get(2)
        if (item != null && !(marker == "*" && indent == 0)) {
            val ordered = marker!!.first().isDigit()
            while (
                stack.isNotEmpty() &&
                    (stack.last().indent > indent ||
                        (stack.last().indent == indent && stack.last().ordered != ordered))
            ) finish()
            if (stack.isEmpty() || stack.last().indent < indent)
                stack.add(Open(number, indent, ordered, number))
            val group = stack.last()
            group.count++
            // Nest according to the original whitespace, but align to the displayed parent.
            val column = stack.getOrNull(stack.lastIndex - 1)?.bodyColumn ?: 0
            val spacing = item.groupValues[3].ifEmpty { " " }
            var text = item.groupValues[4]
            val checkbox = check.matchEntire(text)
            val prefix =
                when (checkbox?.groupValues?.get(1)) {
                    " " -> "☐"
                    "X",
                    "x" -> "☑"
                    "-" -> "◩"
                    else -> if (ordered) marker else "•"
                }
            if (checkbox != null) text = checkbox.groupValues[3]
            val sep = if (ordered) null else descriptionSeparator.find(text)
            val term = sep?.let { text.take(it.range.first) }
            if (sep != null) text = text.drop(sep.range.last + 1)
            val displayed = if (ordered && checkbox != null) "$marker $prefix" else prefix
            group.bodyColumn =
                maxOf(indentation(spacing, column + marker.length), column + displayed.length + 1)
            bullets[number] =
                ListBullet(displayed, text, term, stack.lastIndex, column, group.bodyColumn)
        } else {
            while (stack.isNotEmpty() && stack.last().indent >= indent) finish()
            if (stack.isNotEmpty()) {
                for (n in block.first..block.last) continuation[n] = stack.last().bodyColumn
                if (block.blockName != null) {
                    val body = block.first + 1 until block.last
                    val margin =
                        body
                            .filter { lines[it - 1].isNotBlank() }
                            .minOfOrNull { indentation(lines[it - 1]) } ?: 0
                    for (n in body) {
                        val raw = lines[n - 1]
                        val relative = (indentation(raw) - margin).coerceAtLeast(0)
                        blockText[n] = " ".repeat(relative) + raw.trimStart(' ', '\t')
                    }
                }
            }
        }
        stack.forEach { it.last = block.last }
    }
    while (stack.isNotEmpty()) finish()
    return ReaderLists(bullets, groups, continuation, blockText)
}

/** Stable source line numbers are shared by folds, links, and the table of contents. */
fun visibleReaderLines(
    blocks: List<ReaderBlock>,
    lists: ReaderLists,
    expanded: Set<Int>,
    collapsedLists: Set<Int>,
): List<Int> = buildList {
    var hiddenThrough = 0
    for (block in blocks) {
        if (block.first <= hiddenThrough) continue
        add(block.first)
        val list = lists.groups[block.first]
        if (list != null && block.first in collapsedLists) {
            hiddenThrough = list.last
        } else if (block.first in expanded || (block.metadata == null && block.blockName == null)) {
            val end = if (block.blockName != null) block.last - 1 else block.last
            addAll(block.first + 1..end)
        }
    }
}
