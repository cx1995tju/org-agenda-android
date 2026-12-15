package dev.orgagenda.core

import java.net.URI

private val plainWeb = Regex("""https?://[^\s<>"\[\]，。；！？]+""", RegexOption.IGNORE_CASE)

fun webUri(target: String): URI? {
    if (!target.startsWith("https://", true) && !target.startsWith("http://", true)) return null
    return runCatching { URI(target) }.getOrNull()?.takeIf { !it.rawAuthority.isNullOrBlank() }
}

internal fun bareWebLink(text: String, start: Int, until: Int): String? {
    if (start > 0 && text[start - 1].isLetterOrDigit() && text[start - 1].code < 128) return null
    val match = plainWeb.matchAt(text, start) ?: return null
    var url = match.value.take(until - start).trimEnd('.', ',', ';', ':', '!', '?', '\'', '）')
    var excess = url.count { it == ')' } - url.count { it == '(' }
    while (excess > 0 && url.endsWith(')')) {
        url = url.dropLast(1)
        excess--
    }
    return url.takeIf { webUri(it) != null }
}

private val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "svg")

fun isImagePath(path: String) =
    path.substringAfterLast('/').substringAfterLast('.', "").lowercase() in imageExtensions

fun imageAddress(sourcePath: String, target: String): String? {
    val uri = webUri(target)
    if (uri != null) return target.takeIf { isImagePath(uri.path.orEmpty()) }
    val path = decoded(if (target.startsWith("file:", true)) target.substringAfter(':') else target)
    if (!isImagePath(path) || "::" in target) return null
    return repositoryPath(sourcePath, path)
}

data class RepositoryHtmlLink(
    val path: String,
    val query: String? = null,
    val fragment: String? = null,
)

fun isHtmlPath(path: String): Boolean =
    path.endsWith(".html", ignoreCase = true) || path.endsWith(".htm", ignoreCase = true)

fun repositoryHtmlLink(sourcePath: String, target: String): RepositoryHtmlLink? {
    val spec = if (target.startsWith("file:", true)) target.substringAfter(':') else target
    val beforeFragment = spec.substringBefore('#')
    val file = decoded(beforeFragment.substringBefore('?'))
    if (!isHtmlPath(file) || "::" in file) return null
    val path = repositoryPath(sourcePath, file) ?: return null
    return RepositoryHtmlLink(
        path,
        beforeFragment.substringAfter('?', "").ifEmpty { null },
        spec.substringAfter('#', "").ifEmpty { null },
    )
}

/** Resolve a plain Org file link relative to the document in the Git snapshot. */
fun attachmentPath(sourcePath: String, target: String): String? {
    val fileLink = target.startsWith("file:", true)
    if (!fileLink && (target.startsWith('#') || target.startsWith('*'))) return null
    val path = decoded(if (fileLink) target.substringAfter(':') else target)
    if (path.isBlank() || "::" in path) return null
    return repositoryPath(sourcePath, path)
}

internal fun repositoryPath(sourcePath: String, path: String): String? {
    if (
        path.startsWith('~') ||
            path.startsWith("//") ||
            Regex("""^[\w+.-]+:""").containsMatchIn(path)
    )
        return null
    val parts = mutableListOf<String>()
    if (!path.startsWith('/')) parts.addAll(sourcePath.split('/').dropLast(1))
    for (part in path.split('/')) when (part) {
        "",
        "." -> Unit
        ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.lastIndex)
        else -> parts.add(part)
    }
    return parts.joinToString("/")
}

internal fun namedTargets(raw: String): Map<String, Int> = buildMap {
    if ("<<" !in raw) return@buildMap
    val lines = raw.lines()
    for (block in readerBlocks(lines)) {
        if (block.literal || block.metadata != null) continue
        for (n in block.first..block.last) {
            if ("<<" in lines[n - 1])
                inlineMarkup(lines[n - 1]).forEach { run -> run.anchor?.let { putIfAbsent(it, n) } }
        }
    }
}
