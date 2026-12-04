package dev.orgagenda.core

import java.time.Duration
import java.time.LocalDate
import java.time.Period
import java.time.temporal.ChronoUnit

data class Row(val entry: Entry, val label: String = "")

data class Section(val name: String, val rows: List<Row>)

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
): List<Section> {
    val dated = entries.filter { !it.archived && it.dates.isNotEmpty() }
    return generateSequence(from) { it.plusDays(1) }
        .takeWhile { it < until }
        .mapNotNull { day ->
            val hits =
                dated
                    .mapNotNull { entry ->
                        val stamps =
                            entry.dates.filter { it.matches(day, today, entry.state in finished) }
                        if (stamps.isEmpty()) null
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

val views =
    listOf(
        "Agenda",
        "project",
        "NEXT",
        "TODO",
        "SOMEDAY",
        "WATCH",
        "WAITING",
        "CANCELLED",
        "done",
        "WARNING",
        "标签／属性／状态",
        "关键词搜索",
        "工时报表",
        "组合视图",
    )

fun listing(
    entries: List<Entry>,
    view: String,
    query: String = "",
    today: LocalDate = LocalDate.now(),
): List<Row> {
    val match =
        when (view) {
            "project",
            "WARNING" -> compileQuery("+" + view.lowercase(), today = today)
            "标签／属性／状态" -> compileQuery(query, today = today)
            else -> null
        }
    val byTags = match != null || view in listOf("NEXT", "SOMEDAY")
    val order =
        if (byTags) compareBy<Entry>({ it.priority.ifEmpty { "B" } }, { it.path }, { it.line })
        else
            compareBy<Entry>(
                { states.indexOf(it.state).takeIf { n -> n >= 0 } ?: 99 },
                { it.fileCategory },
                { it.path },
                { it.line },
            )
    return entries
        .filter { e ->
            when {
                view == "关键词搜索" ->
                    e.level > 0 &&
                        query.isNotBlank() &&
                        (e.title.contains(query, true) || e.body.contains(query, true))
                e.archived -> false
                match != null -> match(e) && (view != "标签／属性／状态" || query.isNotBlank())
                view == "TODO" -> e.state in states && e.state !in finished
                view == "done" ->
                    e.state in finished &&
                        listOf("daily", "weekly").none { e.category.contains(it, true) }
                else -> e.state == view
            }
        }
        .sortedWith(order)
        .map(::Row)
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

fun clockSections(entries: List<Entry>, from: LocalDate, until: LocalDate): List<Section> {
    val rows = clockReport(entries, from, until)
    fun total(group: List<Row>): String {
        val minutes =
            group.sumOf { r ->
                r.label.substringBefore(':').toLong() * 60 + r.label.substringAfter(':').toLong()
            }
        return "%d:%02d".format(minutes / 60, minutes % 60)
    }
    return listOf(Section("总工时 " + total(rows), emptyList())) +
        rows
            .groupBy { it.entry.path }
            .map { (path, group) -> Section(path + " · " + total(group), group) }
}
