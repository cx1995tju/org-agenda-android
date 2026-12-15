package dev.orgagenda.core

import java.time.LocalDate

data class OutlineRow(
    val title: String,
    val depth: Int,
    val target: Location?,
    val entry: Entry? = null,
) : AgendaLine

private class Heading(val entry: Entry) {
    val children = mutableListOf<Heading>()
}

// A directory can have both matching index.org headings and child files.
private class PathNode(val label: String) {
    val children = linkedMapOf<String, PathNode>()
    val roots = mutableListOf<Heading>()

    fun add(root: Heading) {
        val parts = root.entry.path.split('/')
        var node = this
        for (directory in parts.dropLast(1)) {
            node = node.children.getOrPut("$directory/") { PathNode("$directory/") }
        }
        val name = parts.last()
        if (name != "index.org") node = node.children.getOrPut(name) { PathNode(name) }
        node.roots.add(root)
    }

    fun commonDirectory(): PathNode {
        var node = this
        while (node.roots.isEmpty() && node.children.size == 1) {
            val only = node.children.values.first()
            if (!only.label.endsWith('/')) break
            node = only
        }
        return node
    }
}

/** Scan in source order, including non-matches that end a previously visible subtree. */
fun agendaOutline(
    entries: List<Entry>,
    view: String,
    query: String = "",
    today: LocalDate = LocalDate.now(),
    opportunityTags: Set<String> = defaultOpportunityTags,
    keep: (Entry) -> Boolean = { true },
): List<OutlineRow> = buildList {
    val matches = listMatcher(view, query, today, opportunityTags)
    val byPriority = view in setOf(opportunities, "WARNING", "标签／属性／状态", "project")
    val roots = mutableListOf<Heading>()
    val ancestors = mutableListOf<Heading>()
    for (entry in entries) {
        if (ancestors.lastOrNull()?.entry?.path != entry.path) ancestors.clear()
        while (ancestors.isNotEmpty() && ancestors.last().entry.level >= entry.level) {
            ancestors.removeAt(ancestors.lastIndex)
        }
        if (!matches(entry) || !keep(entry)) continue
        val parent = ancestors.lastOrNull { it.entry.category.equals(entry.category, true) }
        val heading = Heading(entry)
        (parent?.children ?: roots).add(heading)
        ancestors.add(heading)
    }

    fun ordered(nodes: List<Heading>): List<Heading> =
        if (byPriority) nodes.sortedBy { it.entry.priority.ifEmpty { "B" } } else nodes

    fun addHeading(node: Heading, depth: Int, label: String? = null) {
        val e = node.entry
        val title =
            when {
                e.level > 0 || label == null -> e.agendaTitle()
                depth == 0 -> label
                else -> {
                    val filename = e.path.substringAfterLast('/')
                    val showTitle =
                        e.title != filename && e.title != filename.substringBeforeLast('.')
                    "[FILE] " + label + if (showTitle) " — " + e.title else ""
                }
            }
        add(OutlineRow(title, depth, Location(e.path, e.line), e))
        for (child in ordered(node.children)) addHeading(child, depth + 1)
    }

    fun addPath(node: PathNode, depth: Int, label: String) {
        val first = node.roots.firstOrNull()?.entry
        if (first?.level == 0) {
            addHeading(node.roots.first(), depth, label)
        } else {
            add(OutlineRow(label, depth, first?.let { Location(it.path, 1) }))
            for (root in node.roots) addHeading(root, depth + 1)
        }
        for (child in node.children.values) addPath(child, depth + 1, child.label)
    }

    val groups = ordered(roots).groupBy { it.entry.category.lowercase() }
    for (group in (if (byPriority) groups else groups.toSortedMap()).values) {
        val first = group.first().entry
        val label = first.category + ":"
        if (
            first.path.substringAfterLast('/') != "index.org" &&
                group.all { it.entry.path == first.path }
        ) {
            add(OutlineRow(label, 0, null))
            for (root in group) addHeading(root, 1)
        } else {
            val tree = PathNode("")
            group.forEach(tree::add)
            addPath(tree.commonDirectory(), 0, label)
        }
    }
}
