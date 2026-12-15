package dev.orgagenda.core

import java.time.LocalDate
import java.time.LocalTime
import java.time.Period

val states = listOf("NEXT", "ACTIVE", "TODO", "WATCH", "SOMEDAY", "WAITING", "DONE", "CANCELLED")
val finished = states.drop(5).toSet()

data class Stamp(
    val kind: String,
    val date: LocalDate,
    val end: LocalDate?,
    val time: String?,
    val repeat: Period?,
    val adjust: Period?,
    val endTime: String? = null,
    val repeatFromCompletion: Boolean = false,
)

data class Entry(
    val path: String,
    val line: Int,
    val level: Int,
    val title: String,
    val body: String,
    val category: String,
    val state: String,
    val priority: String,
    val tags: Set<String>,
    val props: Map<String, String>,
    val dates: List<Stamp>,
    val archived: Boolean,
    val clocks: List<Pair<java.time.LocalDateTime, java.time.LocalDateTime>>,
    val fileCategory: String = category,
    // Keep displayed tags separate from file-tag exclusions and result-only matches.
    val matchTags: Set<String> = tags,
    val filterTags: Set<String> = matchTags,
)

data class Document(val path: String, val raw: String, val entries: List<Entry>) {
    val targets: Map<String, Int> by lazy { namedTargets(raw) }
}

private val heading = Regex("""^(\*+) +(.*)$""")
private val directive = Regex("""(?i)^\s*#\+([\w_]+):\s*(.*)$""")
private val property = Regex("""^\s*:([^:\s]+):\s*(.*?)\s*$""")
private val suffix = Regex("""(?:^|\s)(:[\w@#%_:\p{L}.-]+:)\s*$""")
private val timestamp =
    Regex(
        """(?:(SCHEDULED|DEADLINE):\s*)?<(\d{4}-\d\d-\d\d)([^>]*)>(?:--<(\d{4}-\d\d-\d\d)([^>]*)>)?"""
    )
private val clock =
    Regex(
        """CLOCK:\s*\[(\d{4}-\d\d-\d\d)[^]\n]*?(\d\d:\d\d)]--\[(\d{4}-\d\d-\d\d)[^]\n]*?(\d\d:\d\d)]"""
    )
private val clockTime = Regex("""\b\d{1,2}:\d\d(?:-\d{1,2}:\d\d)?""")
private val adjustment = Regex("""(\.\+|\+\+|\+|--|-)(\d+)([dwmy])""")
private val priorityMarker = Regex("""^\[#([A-Za-z0-9])]\s*""")
private val blockStart = Regex("""(?i)^\s*#\+BEGIN_(\w+)\b.*""")

fun tags(value: String) = value.split(Regex("""[:\s]+""")).filter(String::isNotBlank).toSet()

internal fun exclusions(value: String?, own: Set<String>): Set<String> =
    when (value?.lowercase()) {
        null -> emptySet()
        "",
        "t",
        "true" -> own
        else -> tags(value)
    }

private fun stamp(match: MatchResult): Stamp? {
    val (kind, start, detail, end, endDetail) = match.destructured
    val date = runCatching { LocalDate.parse(start) }.getOrNull() ?: return null
    val periods =
        adjustment
            .findAll(detail)
            .mapNotNull {
                val n =
                    it.groupValues[2].toIntOrNull()?.takeIf { v -> v in 1..10000 }
                        ?: return@mapNotNull null
                val period =
                    when (it.groupValues[3]) {
                        "w" -> Period.ofWeeks(n)
                        "m" -> Period.ofMonths(n)
                        "y" -> Period.ofYears(n)
                        else -> Period.ofDays(n)
                    }
                it.groupValues[1].startsWith("-") to period
            }
            .toMap()
    val startTime = clockTime.find(detail)?.value
    val endTime = clockTime.find(endDetail)?.value
    val time =
        if (end == start && startTime != null && endTime != null) "$startTime-$endTime"
        else startTime
    return Stamp(
        kind,
        date,
        runCatching { LocalDate.parse(end) }.getOrNull(),
        time,
        periods[false],
        periods[true],
        endTime,
        detail.contains(".+"),
    )
}

private fun defaultCategory(path: String): String {
    val directory = path.substringBeforeLast('/', "")
    val parent = directory.substringAfterLast('/')
    val stem = path.substringAfterLast('/').substringBeforeLast('.')
    return when {
        parent == "weekly_record" -> "weekly"
        parent.isEmpty() -> stem
        stem == "index" -> directory.split('/').takeLast(2).joinToString("/")
        else -> "$parent/$stem"
    }.take(32)
}

fun parseOrg(path: String, raw: String): Document {
    val lines = raw.lines()
    var block = ""
    val visible =
        lines.map { line ->
            if (block.isNotEmpty()) {
                if (line.trim().equals("#+END_" + block, true)) block = ""
                ""
            } else {
                block = blockStart.matchEntire(line)?.groupValues?.get(1).orEmpty()
                if (block.isEmpty() && !line.trimStart().startsWith("# ")) line else ""
            }
        }
    val headers = visible.mapIndexedNotNull { i, s -> heading.matchEntire(s)?.let { i to it } }
    val directives = mutableMapOf<String, String>()
    for (text in visible) {
        if (heading.matches(text)) break
        val match = directive.matchEntire(text) ?: continue
        val key = match.groupValues[1].uppercase()
        val value = match.groupValues[2].trim()
        directives.putIfAbsent(key, value)
    }
    val cat = directives["CATEGORY"]?.ifBlank { null } ?: defaultCategory(path)
    val fileTags = tags(directives["FILETAGS"].orEmpty())
    val disabled = directives["DISABLE_FILETAGS_FILTER"]?.let(::tags)
    val excludedFileTags =
        when {
            disabled == null -> emptySet()
            disabled.isEmpty() -> fileTags
            else ->
                fileTags.filterTo(mutableSetOf()) { tag -> disabled.any { it.equals(tag, true) } }
        }
    val enabledFileTags = fileTags - excludedFileTags
    val inheritedFileTags = fileTags - exclusions(directives["NOINHERIT"], fileTags)
    val archive = path.endsWith(".org_archive")
    val entries = mutableListOf<Entry>()
    val fileProps =
        directives["DISABLE_FILETAGS_FILTER"]?.let { mapOf("DISABLE_TAG_FILTER" to it) }.orEmpty()
    if (fileTags.isNotEmpty())
        entries +=
            Entry(
                path,
                1,
                0,
                directives["TITLE"] ?: path.substringAfterLast('/').substringBeforeLast('.'),
                "",
                cat,
                "",
                "",
                fileTags,
                fileProps,
                emptyList(),
                archive,
                emptyList(),
                matchTags = enabledFileTags,
            )
    data class Parent(val entry: Entry, val excluded: Set<String>)
    val stack = mutableListOf<Parent>()
    headers.forEachIndexed { idx, (i, match) ->
        val level = match.groupValues[1].length
        while (stack.isNotEmpty() && stack.last().entry.level >= level) stack.removeAt(
            stack.lastIndex
        )
        val until = headers.getOrNull(idx + 1)?.first ?: lines.size
        val section = visible.subList(i + 1, until)
        var drawer = false
        val props = mutableMapOf<String, String>()
        val content =
            section.filter { line ->
                when {
                    line.trim().equals(":PROPERTIES:", true) -> {
                        drawer = true
                        false
                    }
                    drawer -> {
                        if (line.trim().equals(":END:", true)) drawer = false
                        else
                            property.matchEntire(line)?.let {
                                props[it.groupValues[1].uppercase()] = it.groupValues[2]
                            }
                        false
                    }
                    else -> true
                }
            }
        var title = match.groupValues[2].trim()
        val tagMatch = suffix.find(title)
        val own = tags(tagMatch?.groupValues?.get(1).orEmpty())
        if (tagMatch != null) title = title.take(tagMatch.range.first).trimEnd()
        val state = title.substringBefore(' ').takeIf { it in states }.orEmpty()
        if (state.isNotEmpty()) title = title.removePrefix(state).trimStart()
        val priority = priorityMarker.find(title)?.groupValues?.get(1).orEmpty()
        title = title.replaceFirst(priorityMarker, "")
        val inherited = stack.lastOrNull()?.entry?.tags ?: inheritedFileTags
        val effective = inherited - stack.flatMap { it.excluded }.toSet() + own
        val matchTags =
            if (excludedFileTags.isEmpty()) effective else effective - excludedFileTags + own
        val filterTags =
            if (matchTags.containsAll(enabledFileTags)) matchTags else matchTags + enabledFileTags
        val body = lines.subList(i + 1, until).joinToString("\n")
        val dates =
            (listOf(title) + content).flatMap { timestamp.findAll(it).mapNotNull(::stamp).toList() }
        val clocks =
            content.mapNotNull { line ->
                clock.find(line)?.destructured?.let { (a, b, c, d) ->
                    runCatching {
                            LocalDate.parse(a).atTime(LocalTime.parse(b)) to
                                LocalDate.parse(c).atTime(LocalTime.parse(d))
                        }
                        .getOrNull()
                }
            }
        val entry =
            Entry(
                path,
                i + 1,
                level,
                title,
                body,
                props["CATEGORY"]?.ifBlank { null } ?: stack.lastOrNull()?.entry?.category ?: cat,
                state,
                priority,
                effective,
                props,
                dates,
                archive ||
                    stack.lastOrNull()?.entry?.archived == true ||
                    effective.any { it.equals("ARCHIVE", true) },
                clocks,
                cat,
                matchTags,
                filterTags,
            )
        entries += entry
        stack += Parent(entry, exclusions(props["NOINHERIT"], own))
    }
    return Document(path, raw, entries)
}
