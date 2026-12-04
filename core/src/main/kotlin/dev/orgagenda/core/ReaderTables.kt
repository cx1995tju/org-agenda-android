package dev.orgagenda.core

data class TableLine(val cells: List<String>, val separator: Boolean = false)

data class ReaderTable(val first: Int, val rows: List<TableLine>)

fun readerTables(lines: List<String>, blocks: List<ReaderBlock>): List<ReaderTable> = buildList {
    var first = 0
    val rows = mutableListOf<TableLine>()
    fun flush() {
        if (rows.isNotEmpty()) add(ReaderTable(first, rows.toList()))
        rows.clear()
    }
    for (block in blocks) {
        val dynamic = lines[block.first - 1].trimStart().startsWith("#+BEGIN:", true)
        for (n in block.first..block.last) {
            val text = lines[n - 1].trim()
            if (block.metadata != null || (block.literal && !dynamic) || !text.startsWith('|')) {
                flush()
                continue
            }
            if (rows.isEmpty()) first = n
            val body = text.drop(1).removeSuffix("|")
            if (body.isNotBlank() && body.all { it in "-+|: " } && '-' in body)
                rows.add(TableLine(emptyList(), true))
            else {
                val cells =
                    body.split(Regex("""(?<!\\)\|""")).map {
                        it.trim().replace("\\|", "|").replace("\\vert{}", "|")
                    }
                rows.add(TableLine(cells))
            }
        }
    }
    flush()
}
