package dev.orgagenda

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.orgagenda.core.RepositoryHtmlLink
import dev.orgagenda.core.isHtmlPath
import dev.orgagenda.core.isImagePath
import dev.orgagenda.core.searchFilePaths
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun RepositoryMenuButton(open: () -> Unit) {
    IconButton(onClick = open) { Icon(Icons.Default.Menu, contentDescription = "浏览仓库目录") }
}

@Composable
internal fun Directory(
    snapshot: Snapshot,
    path: String,
    drawerOpen: Boolean,
    query: String,
    updateQuery: (String) -> Unit,
    enter: (String) -> Unit,
    open: (String) -> Unit,
    agenda: () -> Unit,
) {
    val focus = LocalFocusManager.current
    var searchFocused by remember { mutableStateOf(false) }
    LaunchedEffect(drawerOpen) { if (!drawerOpen && searchFocused) focus.clearFocus() }
    val folders = rememberSaveableStateHolder()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text("仓库目录", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = agenda) { Text("回到 Agenda") }
    }
    OutlinedTextField(
        value = query,
        onValueChange = updateQuery,
        label = { Text("搜索仓库文件") },
        singleLine = true,
        modifier =
            Modifier.fillMaxWidth().padding(horizontal = 12.dp).onFocusChanged {
                searchFocused = it.hasFocus
            },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        trailingIcon =
            if (query.isEmpty()) null
            else
                ({
                    IconButton(
                        onClick = {
                            updateQuery("")
                            focus.clearFocus()
                        }
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "清除搜索")
                    }
                }),
    )
    if (query.isNotBlank()) {
        key(snapshot.revision, query.trim()) {
            FileSearchResults(snapshot, query.trim()) { file ->
                focus.clearFocus()
                open(file)
            }
        }
        return
    }
    val entries =
        remember(snapshot, path) {
            snapshot.children[path]
                .orEmpty()
                .sortedWith(
                    compareBy(
                        { it.kind != ItemKind.DIRECTORY },
                        { it.name.lowercase() },
                        { it.name },
                    )
                )
        }
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        TextButton(onClick = { enter("") }, enabled = path.isNotEmpty()) { Text("根目录") }
        key(path) {
            val scroll = rememberScrollState()
            Row(
                Modifier.weight(1f).horizontalScroll(scroll),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                var prefix = ""
                path
                    .split('/')
                    .filter { it.isNotEmpty() }
                    .forEach { name ->
                        val target = if (prefix.isEmpty()) name else "$prefix/$name"
                        prefix = target
                        Text("›")
                        TextButton(onClick = { enter(target) }, enabled = target != path) {
                            Text(name, maxLines = 1)
                        }
                    }
            }
            LaunchedEffect(scroll.maxValue) {
                if (scroll.maxValue != Int.MAX_VALUE) scroll.scrollTo(scroll.maxValue)
            }
        }
    }
    HorizontalDivider()
    if (entries.isEmpty()) Text("目录为空", Modifier.padding(16.dp))
    folders.SaveableStateProvider(path) {
        LazyColumn {
            items(entries, key = { it.path }) { file ->
                val folder = file.kind == ItemKind.DIRECTORY
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { if (folder) enter(file.path) else open(file.path) }
                        .padding(16.dp)
                ) {
                    Text(file.name, Modifier.weight(1f))
                    if (folder)
                        Text(
                            "进入 ›",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun FileSearchResults(snapshot: Snapshot, query: String, open: (String) -> Unit) {
    val matches by
        produceState<List<String>?>(null, snapshot, query) {
            value =
                withContext(Dispatchers.Default) {
                    val paths =
                        snapshot.files.values
                            .asSequence()
                            .onEach { ensureActive() }
                            .filter { it.kind != ItemKind.DIRECTORY }
                            .map { it.path }
                    searchFilePaths(paths, query)
                }
        }
    val paths = matches
    when {
        paths == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        paths.isEmpty() -> Text("没有匹配的文件", Modifier.padding(16.dp))
        else ->
            LazyColumn {
                items(paths, key = { it }) { path ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable { open(path) }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text(path.substringAfterLast('/'))
                        Text(
                            path,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider()
                }
            }
    }
}

@Composable
private fun FileHeader(path: String, back: () -> Unit, browse: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        RepositoryMenuButton(browse)
        TextButton(onClick = back) { Text("返回") }
        Text(path, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
    }
    HorizontalDivider()
}

@Composable
internal fun FilePreview(snapshot: Snapshot, item: RepoItem, back: () -> Unit, browse: () -> Unit) {
    FileHeader(item.path, back, browse)
    if (item.kind == ItemKind.FILE) {
        val html = isHtmlPath(item.path)
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        TextButton(
            onClick = {
                scope.launch {
                    if (html) openRepositoryHtml(context, snapshot, RepositoryHtmlLink(item.path))
                    else openAttachment(context, snapshot, item)
                }
            }
        ) {
            Text(if (html) "用浏览器打开" else "选择应用打开")
        }
    }
    if (item.kind == ItemKind.SUBMODULE) {
        Text("Git 子模块 · " + item.id, Modifier.padding(16.dp))
    } else if (item.kind == ItemKind.FILE && isImagePath(item.path)) {
        ReaderImage(snapshot, item.path, item.name)
    } else {
        val preview by
            produceState<List<String>?>(null, item) {
                value =
                    withContext(Dispatchers.IO) {
                        runCatching {
                                openBlob(snapshot.gitDir, item.id).use { stream ->
                                    val bytes = ByteArray(65537)
                                    var count = 0
                                    while (count < bytes.size) {
                                        val read = stream.read(bytes, count, bytes.size - count)
                                        if (read <= 0) break
                                        count += read
                                    }
                                    require(bytes.take(count).none { it == 0.toByte() })
                                    val truncated = count == bytes.size
                                    val buffer =
                                        ByteBuffer.wrap(bytes, 0, count.coerceAtMost(65536))
                                    val chars = java.nio.CharBuffer.allocate(buffer.remaining())
                                    Charsets.UTF_8.newDecoder()
                                        .decode(buffer, chars, !truncated)
                                        .throwIfError()
                                    chars.flip()
                                    chars.toString().lines() +
                                        if (truncated) listOf("… 仅预览前 64 KiB") else emptyList()
                                }
                            }
                            .getOrElse { listOf("此文件暂不支持文本预览") }
                    }
            }
        if (preview == null) LinearProgressIndicator()
        else
            LazyColumn(contentPadding = PaddingValues(16.dp)) {
                items(preview.orEmpty()) { line ->
                    SelectionContainer {
                        Text(line.ifEmpty { " " }, fontFamily = FontFamily.Monospace)
                    }
                }
            }
    }
}

private fun java.nio.charset.CoderResult.throwIfError() {
    if (isError) throwException()
}
