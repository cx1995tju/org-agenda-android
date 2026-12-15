package dev.orgagenda.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

private typealias Predicate = (Entry) -> Boolean

private val clause =
    Regex(
        """(?:(category|tag)?~"((?:\\.|[^"\\])*)"|([\w@]+)(<>|<=|>=|=|<|>)("[^"]*"|[^\s/+|]+)|([^+&|/\s-]+))""",
        RegexOption.IGNORE_CASE,
    )

private fun vimPattern(pattern: String): Regex {
    val options = if ("\\C" in pattern) emptySet() else setOf(RegexOption.IGNORE_CASE)
    var value = pattern.replace("\\C", "").replace("\\c", "")
    value =
        when {
            value.startsWith("\\V") -> Regex.escape(value.drop(2))
            value.startsWith("\\v") -> value.drop(2)
            else ->
                buildString {
                    var i = 0
                    while (i < value.length) {
                        val ch = value[i++]
                        when {
                            ch == '\\' && i < value.length -> {
                                val next = value[i++]
                                when (next) {
                                    in "+?()|{}" -> append(next)
                                    '<',
                                    '>' -> append("\\b")
                                    else -> append('\\').append(next)
                                }
                            }
                            ch in "+?()|{}" -> append('\\').append(ch)
                            else -> append(ch)
                        }
                    }
                }
        }
    return Regex(value, options)
}

private fun Entry.value(key: String, today: LocalDate): String =
    when (key.uppercase()) {
        "CATEGORY" -> category
        "TODO" -> state
        "LEVEL" -> level.toString()
        "PRIORITY" -> priority
        "DEADLINE",
        "SCHEDULED" -> dates.firstOrNull { it.kind == key.uppercase() }?.date?.toString().orEmpty()
        "CLOSED" ->
            Regex("""CLOSED:\s*\[(\d{4}-\d\d-\d\d)""").find(body)?.groupValues?.get(1).orEmpty()
        "AGE" ->
            Regex("""\d{4}-\d\d-\d\d""")
                .find(
                    props["CREATED"]
                        ?: dates.firstOrNull { it.kind == "SCHEDULED" }?.date?.toString().orEmpty()
                )
                ?.value
                ?.let {
                    runCatching { ChronoUnit.DAYS.between(LocalDate.parse(it), today).toString() }
                        .getOrNull()
                } ?: "-1"
        else -> props[key.uppercase()].orEmpty()
    }

private fun dateOperand(value: String, today: LocalDate): LocalDate? {
    val raw = value.trim('<', '>', '[', ']').substringBefore(' ')
    if (raw == "today") return today
    if (raw == "tomorrow") return today.plusDays(1)
    val relative = Regex("""([+-]\d+)([dwmy])""").matchEntire(raw)
    if (relative != null) {
        val n = relative.groupValues[1].toIntOrNull()?.toLong() ?: return null
        return when (relative.groupValues[2]) {
            "w" -> today.plusWeeks(n)
            "m" -> today.plusMonths(n)
            "y" -> today.plusYears(n)
            else -> today.plusDays(n)
        }
    }
    return runCatching { LocalDate.parse(raw) }.getOrNull()
}

private fun compareValue(
    left: String,
    operator: String,
    right: String,
    today: LocalDate,
    numeric: Boolean,
    folded: Boolean,
): Boolean {
    val a = left.toDoubleOrNull()
    val b = right.toDoubleOrNull()
    val cmp =
        when {
            numeric -> (a ?: return false).compareTo(b ?: return false)
            right.startsWith('<') && right.endsWith('>') ->
                (dateOperand(left, today) ?: return false).compareTo(
                    dateOperand(right, today) ?: return false
                )
            else -> left.compareTo(right, folded)
        }
    return when (operator) {
        "=" -> cmp == 0
        "<>" -> cmp != 0
        "<" -> cmp < 0
        "<=" -> cmp <= 0
        ">" -> cmp > 0
        else -> cmp >= 0
    }
}

fun compileQuery(
    input: String,
    resultFilter: Boolean = false,
    knownNames: Set<String> = emptySet(),
    today: LocalDate = LocalDate.now(),
): (Entry) -> Boolean {
    fun Entry.queryTags() = if (resultFilter) filterTags else tags
    val expression = input.trim()
    if (expression.isEmpty()) return { true }
    val alternatives = mutableListOf<MutableList<Predicate>>(mutableListOf())
    val searched = mutableSetOf<String>()
    val names = knownNames.sortedByDescending(String::length)
    var statesFilter: Predicate = { true }
    var i = 0
    while (i < expression.length) {
        val ch = expression[i]
        if (ch.isWhitespace()) {
            i++
            continue
        }
        if (ch == '|') {
            require(alternatives.last().isNotEmpty()) { "缺少筛选条件" }
            alternatives.add(mutableListOf())
            i++
            continue
        }
        if (ch == '&') {
            require(alternatives.last().isNotEmpty() && i + 1 < expression.length) { "缺少筛选条件" }
            i++
            continue
        }
        val negative = ch == '-'
        if (negative || ch == '+') i++
        val predicate: Predicate
        if (expression.getOrNull(i) == '/') {
            i++
            if (resultFilter) {
                val end = expression.indexOf('/', i)
                require(end >= i) { "标题筛选需要以 / 结尾" }
                val regex = vimPattern(expression.substring(i, end))
                predicate = { e ->
                    regex.containsMatchIn(e.title) ||
                        e.level == 0 &&
                            (regex.containsMatchIn(e.category) || regex.containsMatchIn(e.path))
                }
                i = end + 1
            } else {
                val groups =
                    expression.substring(i).split('|').map { group ->
                        Regex("""[+-]?[\w]+""").findAll(group).map { it.value }.toList()
                    }
                require(groups.all { it.isNotEmpty() }) { "缺少 TODO 状态" }
                statesFilter = { e ->
                    groups.any { terms ->
                        terms.all {
                            if (it.startsWith('-')) !e.state.equals(it.drop(1), true)
                            else e.state.equals(it.trimStart('+'), true)
                        }
                    }
                }
                break
            }
        } else {
            val literal =
                names.firstOrNull { name ->
                    expression.regionMatches(i, name, 0, name.length, true) &&
                        expression.getOrNull(i + name.length).let { it == null || it in "+-&|/ " }
                }
            val match = if (literal == null) clause.matchAt(expression, i) else null
            require(literal != null || match != null) { "无法识别的表达式：" + expression.drop(i) }
            val g = match?.groupValues.orEmpty()
            when {
                literal != null || g[6].isNotEmpty() -> {
                    val name = literal ?: g[6]
                    if (!negative) searched += name.lowercase()
                    predicate = { e ->
                        e.queryTags().any { it.equals(name, ignoreCase = resultFilter) } ||
                            (resultFilter && e.category.equals(name, true))
                    }
                }
                g[3].isNotEmpty() -> {
                    val expected = g[5].trim('"')
                    val numeric = !g[5].startsWith('"') && expected.toDoubleOrNull() != null
                    predicate = { e ->
                        compareValue(
                            e.value(g[3], today),
                            g[4],
                            expected,
                            today,
                            numeric,
                            resultFilter && g[3].equals("category", true),
                        )
                    }
                }
                else -> {
                    val regex = vimPattern(g[2])
                    predicate = { e ->
                        (g[1].lowercase() != "tag" && regex.containsMatchIn(e.category)) ||
                            (g[1].lowercase() != "category" &&
                                e.queryTags().any(regex::containsMatchIn))
                    }
                }
            }
            i += literal?.length ?: match!!.value.length
        }
        alternatives.last().add(if (negative) { e -> !predicate(e) } else predicate)
    }
    require(alternatives.size == 1 || alternatives.last().isNotEmpty()) { "缺少筛选条件" }
    return { e ->
        val disabled = e.props["DISABLE_TAG_FILTER"]
        val suppressed =
            !resultFilter &&
                disabled != null &&
                (disabled.lowercase() in setOf("", "t", "true") ||
                    tags(disabled).any { it.lowercase() in searched })
        !suppressed && statesFilter(e) && alternatives.any { group -> group.all { it(e) } }
    }
}

/** Complete the longest possible name first, since a category may contain hyphens. */
fun filterCompletions(input: String, names: Set<String>): List<String> {
    var start = 0
    val used = mutableSetOf<String>()
    while (true) {
        val prefix = input.substring(start)
        val base = input.take(start)
        val matches =
            names
                .asSequence()
                .filter { it.startsWith(prefix, true) && it.lowercase() !in used && it != prefix }
                .distinctBy { it.lowercase() }
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
                .map { base + it }
                .toList()
        if (matches.isNotEmpty()) return matches
        val operator = input.indexOfAny(charArrayOf('+', '-', '&', '|'), start)
        if (operator < 0) return emptyList()
        used += input.substring(start, operator).lowercase()
        start = operator + 1
    }
}
