package dev.orgagenda.core

import java.time.Duration
import java.time.LocalDate
import java.time.Period
import java.time.temporal.ChronoUnit

fun Entry.agendaTitle(): String =
    listOf(
            if (level == 0) "[FILE]" else state,
            priority.takeIf { it.isNotEmpty() }?.let { "[#$it]" }.orEmpty(),
            title,
        )
        .filter(String::isNotBlank)
        .joinToString(" ")

sealed interface AgendaLine

data class Row(val entry: Entry, val label: String = "") : AgendaLine

data class Section<out T : AgendaLine>(val name: String, val rows: List<T>)

private fun Stamp.occurs(day: LocalDate): Boolean {
    if (day == date || (kind.isEmpty() && end != null && day in date..end)) return true
    val step = repeat ?: return false
    if (day < date) return false
    if (step.days > 0) return ChronoUnit.DAYS.between(date, day) % step.days == 0L
    val months = (day.year - date.year) * 12L + day.monthValue - date.monthValue
    return months % step.toTotalMonths() == 0L && day == date.plusMonths(months)
}

private fun Stamp.matches(day: LocalDate, today: LocalDate, done: Boolean): Boolean {
    if (done && kind == "DEADLINE") return false
    if (kind == "SCHEDULED" && adjust != null)
        return !done && day == today && day >= date.plus(adjust)
    if (occurs(day)) return true
    if (day != today || done) return false
    return when (kind) {
        "DEADLINE" -> today >= date.minus(adjust ?: Period.ofDays(14))
        "SCHEDULED" -> today > date
        else -> false
    }
}

private fun Stamp.label(day: LocalDate): String {
    val difference = ChronoUnit.DAYS.between(day, date)
    val label =
        when {
            kind == "DEADLINE" && !occurs(day) ->
                if (difference < 0) "逾期 " + -difference + " 天" else "还有 " + difference + " 天到期"
            kind == "DEADLINE" -> "截止"
            kind == "SCHEDULED" && !occurs(day) -> "计划已过 " + -difference + " 天"
            kind == "SCHEDULED" -> "计划"
            end != null && end > date -> "第 " + (1 + ChronoUnit.DAYS.between(date, day)) + " 天"
            else -> ""
        }
    return listOfNotNull(time, label.takeIf(String::isNotEmpty)).joinToString(" ")
}

fun calendar(
    entries: List<Entry>,
    from: LocalDate,
    until: LocalDate,
    today: LocalDate,
    hideEmpty: Boolean = false,
    keep: (Entry) -> Boolean = { true },
): List<Section<Row>> {
    val dated = entries.filter { !it.archived && it.dates.isNotEmpty() }
    return generateSequence(from) { it.plusDays(1) }
        .takeWhile { it < until }
        .mapNotNull { day ->
            val hits =
                dated
                    .mapNotNull { entry ->
                        val stamps =
                            entry.dates.filter { it.matches(day, today, entry.state in finished) }
                        if (stamps.isEmpty() || !keep(entry)) null
                        else entry to stamps.sortedBy { it.kind != "DEADLINE" }
                    }
                    .sortedWith(
                        compareBy(
                            { (_, stamps) ->
                                stamps
                                    .first()
                                    .takeIf { it.occurs(day) }
                                    ?.time
                                    ?.substringBefore('-')
                                    ?.padStart(5, '0') ?: "99:99"
                            },
                            { it.first.priority.ifEmpty { "B" } },
                            { it.second.first().date },
                            { it.first.path },
                            { it.first.line },
                        )
                    )
            if (hideEmpty && hits.isEmpty()) null
            else
                Section(
                    day.toString(),
                    hits.map { (e, stamps) ->
                        Row(
                            e,
                            stamps
                                .map { it.label(day) }
                                .distinct()
                                .filter(String::isNotBlank)
                                .joinToString(" · "),
                        )
                    },
                )
        }
        .toList()
}

const val nextActive = "NEXT + ACTIVE"
const val fourStates = "NEXT + ACTIVE + WATCH + SOMEDAY"

const val opportunities = "Opportunities"
val defaultOpportunityTags = setOf("thought", "chance", "trend", "idea")

val views =
    listOf(
        "Agenda",
        "NEXT",
        nextActive,
        fourStates,
        "WARNING",
        opportunities,
        "标签／属性／状态",
        "关键词搜索",
        "project",
        "TODO",
        "SOMEDAY",
        "WATCH",
        "WAITING",
        "CANCELLED",
        "done",
        "工时报表",
        "组合视图",
    )

private fun Entry.disablesTag(tag: String): Boolean {
    val value = props["DISABLE_TAG_FILTER"] ?: return false
    return value.isBlank() || tags(value).any { it.equals(tag, true) }
}

internal fun listMatcher(
    view: String,
    query: String,
    today: LocalDate,
    opportunityTags: Set<String>,
): (Entry) -> Boolean {
    if (view == opportunities) {
        val wanted = opportunityTags.mapTo(mutableSetOf()) { it.lowercase() }
        return { entry ->
            !entry.archived &&
                entry.matchTags.any { tag ->
                    tag.lowercase() in wanted && (entry.level == 0 || !entry.disablesTag(tag))
                }
        }
    }
    val match =
        when (view) {
            "project" -> compileQuery("+project", today = today)
            "WARNING" -> compileQuery("warning|WARNING", today = today)
            "标签／属性／状态" -> compileQuery(query, today = today)
            else -> null
        }
    val keywords =
        when (view) {
            nextActive -> setOf("NEXT", "ACTIVE")
            fourStates -> setOf("NEXT", "ACTIVE", "WATCH", "SOMEDAY")
            "TODO" -> states.toSet() - finished
            else -> setOf(view)
        }
    return { e ->
        when {
            view == "关键词搜索" ->
                e.level > 0 &&
                    query.isNotBlank() &&
                    (e.title.contains(query, true) || e.body.contains(query, true))
            e.archived -> false
            match != null -> (view != "标签／属性／状态" || query.isNotBlank()) && match(e)
            view == "done" ->
                e.state in finished &&
                    listOf("daily", "weekly").none { e.category.contains(it, true) }
            else -> e.state in keywords
        }
    }
}

fun listing(
    entries: List<Entry>,
    view: String,
    query: String = "",
    today: LocalDate = LocalDate.now(),
    opportunityTags: Set<String> = defaultOpportunityTags,
): List<Row> =
    agendaOutline(entries, view, query, today, opportunityTags = opportunityTags).mapNotNull {
        it.entry?.let(::Row)
    }

fun clockReport(entries: List<Entry>, from: LocalDate, until: LocalDate): List<Row> =
    entries
        .filterNot { it.archived }
        .mapNotNull { entry ->
            val minutes =
                entry.clocks.sumOf { (start, end) ->
                    Duration.between(
                            maxOf(start, from.atStartOfDay()),
                            minOf(end, until.atStartOfDay()),
                        )
                        .toMinutes()
                        .coerceAtLeast(0)
                }
            if (minutes == 0L) null else Row(entry, "%d:%02d".format(minutes / 60, minutes % 60))
        }

fun clockSections(
    entries: List<Entry>,
    from: LocalDate,
    until: LocalDate,
    keep: (Entry) -> Boolean = { true },
): List<Section<Row>> {
    val rows = clockReport(entries, from, until).filter { keep(it.entry) }
    fun total(group: List<Row>): String {
        val minutes =
            group.sumOf { r ->
                r.label.substringBefore(':').toLong() * 60 + r.label.substringAfter(':').toLong()
            }
        return "%d:%02d".format(minutes / 60, minutes % 60)
    }
    return listOf(Section("总工时 " + total(rows), emptyList<Row>())) +
        rows
            .groupBy { it.entry.path }
            .map { (path, group) -> Section(path + " · " + total(group), group) }
}
