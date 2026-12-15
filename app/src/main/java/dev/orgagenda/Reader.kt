package dev.orgagenda

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.orgagenda.core.*
import java.time.ZoneId
import kotlinx.coroutines.launch

@Composable
internal fun Source(
    snapshot: Snapshot,
    doc: Document,
    line: Int,
    open: (Location) -> Unit,
    back: () -> Unit,
    browse: () -> Unit,
    typesetOnOpen: Boolean,
    modeChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val lines = remember(doc) { doc.raw.lines() }
    val blocks = remember(doc) { readerBlocks(lines) }
    val lists = remember(doc) { readerLists(lines, blocks) }
    val headings = remember(doc) { doc.entries.filter { it.level > 0 }.associateBy { it.line } }
    val byLine =
        remember(blocks) {
            Array(lines.size) { blocks.first() }
                .apply { for (b in blocks) for (n in b.first..b.last) this[n - 1] = b }
        }
    var expanded by rememberSaveable {
        val block = byLine[line.coerceIn(1, lines.size) - 1]
        mutableStateOf(
            arrayListOf<Int>().apply {
                if ((block.metadata != null || block.blockName != null) && line > block.first)
                    add(block.first)
            }
        )
    }
    var collapsedLists by rememberSaveable { mutableStateOf(arrayListOf<Int>()) }
    val visible =
        remember(blocks, lists, expanded, collapsedLists) {
            visibleReaderLines(blocks, lists, expanded.toSet(), collapsedLists.toSet())
        }
    val state = rememberLazyListState(visible.indexOfLast { it <= line }.coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    var focusLine by rememberSaveable { mutableIntStateOf(line) }
    var useFocus by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(state) {
        state.interactionSource.interactions.collect {
            if (it is androidx.compose.foundation.interaction.DragInteraction.Start)
                useFocus = false
        }
    }
    val prefs = remember { context.getSharedPreferences("reader", 0) }
    var fontSize by remember { mutableIntStateOf(prefs.getInt("fontSize", 16)) }
    var outline by rememberSaveable { mutableStateOf(false) }
    var typeset by rememberSaveable { mutableStateOf(typesetOnOpen) }
    var htmlLine by rememberSaveable { mutableIntStateOf(line) }
    var htmlOffset by rememberSaveable { mutableIntStateOf(0) }
    var web by remember { mutableStateOf<TypesetView?>(null) }
    var pendingNative by rememberSaveable { mutableStateOf<Int?>(null) }
    fun returnToSource() {
        val target = htmlLine.coerceIn(1, lines.size)
        val block = byLine[target - 1]
        if (
            target > block.first &&
                (block.metadata != null || block.blockName != null) &&
                block.first !in expanded
        )
            expanded = ArrayList(expanded + block.first)
        collapsedLists =
            ArrayList(
                collapsedLists.filterNot { start ->
                    lists.groups[start]?.let { target in it.first..it.last } == true
                }
            )
        pendingNative = target
        focusLine = target
        useFocus = true
        typeset = false
        modeChanged(false)
    }
    LaunchedEffect(pendingNative, typeset) {
        val target = pendingNative
        if (target != null && !typeset) {
            state.scrollToItem(visible.indexOfLast { it <= target }.coerceAtLeast(0))
            pendingNative = null
        }
    }
    val scale = fontSize / 16f
    fun follow(target: String) {
        if (webUri(target) != null) {
            openWeb(context, target)
            return
        }
        val html = repositoryHtmlLink(doc.path, target)
        if (html != null) {
            scope.launch { openRepositoryHtml(context, snapshot, html) }
            return
        }
        val image = imageAddress(doc.path, target)
        if (image != null && snapshot.files[image]?.kind == ItemKind.FILE) {
            open(Location(image, 1))
            return
        }
        val to = resolveOrgLink(snapshot.documents, doc, target)
        if (to != null) {
            open(to)
            return
        }
        val file = attachmentPath(doc.path, target)?.let(snapshot.files::get)
        if (file?.kind == ItemKind.FILE) {
            scope.launch { openAttachment(context, snapshot, file) }
            return
        }
        Toast.makeText(context, "仓库中找不到链接目标或暂不支持该链接", Toast.LENGTH_SHORT).show()
    }
    if (outline) {
        val current =
            if (typeset) htmlLine else visible.getOrNull(state.firstVisibleItemIndex) ?: line
        DocumentOutline(headings.values.toList(), current, { outline = false }) { entry ->
            outline = false
            focusLine = entry.line
            useFocus = true
            if (typeset) {
                htmlLine = entry.line
                htmlOffset = 0
                web?.jump(entry.line)
                return@DocumentOutline
            }
            val index = visible.binarySearch(entry.line)
            if (index >= 0) scope.launch { state.scrollToItem(index) }
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (typeset) {
            key(snapshot.revision, doc.path) {
                TypesetReader(
                    snapshot,
                    doc,
                    fontSize,
                    htmlLine,
                    htmlOffset,
                    { n, o ->
                        htmlLine = n
                        htmlOffset = o
                    },
                    { web = it },
                    ::follow,
                )
            }
        } else {
            val tables = remember(doc) { readerTables(lines, blocks) }
            val tableStyle = MaterialTheme.typography.bodyMedium.scaled(scale)
            val displays = tables.map { tableDisplay(it, tableStyle, ::follow) }
            val tableIndex =
                remember(tables) {
                    buildMap {
                        tables.forEachIndexed { i, t ->
                            t.rows.indices.forEach { put(t.first + it, i) }
                        }
                    }
                }
            val columnWidth = with(LocalDensity.current) { (fontSize * 0.65f).sp.toDp() }
            val maxIndent = LocalConfiguration.current.screenWidthDp.dp * 0.42f
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = state,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                items(visible, key = { it }) { number ->
                    val block = byLine[number - 1]
                    val group = lists.groups[number]
                    val bullet = lists.bullets[number]
                    val heading = headings[number]
                    val continuation = lists.continuationColumns[number]
                    val column = bullet?.column ?: continuation ?: 0
                    val indent = (columnWidth * column).coerceAtMost(maxIndent)
                    Column(Modifier.fillMaxWidth().padding(start = indent)) {
                        if (group != null) {
                            FoldButton(
                                "列表 · " + group.count + " 项",
                                number !in collapsedLists,
                                scale,
                            ) {
                                collapsedLists = collapsedLists.toggled(number)
                            }
                        }
                        val fold = block.metadata ?: block.blockName
                        if (number == block.first && fold != null) {
                            FoldButton(
                                fold + " · " + (block.last - block.first + 1) + " 行",
                                number in expanded,
                                scale,
                            ) {
                                expanded = expanded.toggled(number)
                            }
                        }
                        val show =
                            number !in collapsedLists &&
                                (fold == null || block.first in expanded) &&
                                !(block.blockName != null && number == block.first)
                        if (show) {
                            val raw = lists.blockText[number] ?: lines[number - 1]
                            val content =
                                when {
                                    heading != null -> raw.trimStart('*').trimStart()
                                    bullet != null -> bullet.body
                                    continuation != null && fold == null && !block.literal ->
                                        raw.trimStart()
                                    else -> raw
                                }
                            val style =
                                when {
                                    heading?.level == 1 -> MaterialTheme.typography.titleLarge
                                    heading != null -> MaterialTheme.typography.titleMedium
                                    block.metadata != null || block.literal ->
                                        MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace
                                        )
                                    else -> MaterialTheme.typography.bodyLarge
                                }.scaled(scale)
                            val literal = block.literal || block.metadata != null
                            val table = tableIndex[number]
                            if (table != null) {
                                OrgTableRow(
                                    displays[table],
                                    number - tables[table].first,
                                    tableStyle,
                                    number == focusLine,
                                )
                            } else if (bullet != null) {
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                    Text(
                                        bullet.prefix,
                                        Modifier.width(
                                            (columnWidth * (bullet.bodyColumn - bullet.column))
                                                .coerceAtMost(maxIndent)
                                        ),
                                        style = style,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Column(Modifier.weight(1f)) {
                                        bullet.term?.let {
                                            ReadingText(
                                                it,
                                                style.copy(fontWeight = FontWeight.SemiBold),
                                                snapshot = snapshot,
                                                sourcePath = doc.path,
                                                onLink = ::follow,
                                            )
                                        }
                                        if (content.isNotEmpty())
                                            ReadingText(
                                                content,
                                                style,
                                                snapshot = snapshot,
                                                sourcePath = doc.path,
                                                onLink = ::follow,
                                            )
                                    }
                                }
                            } else if (content.isBlank()) Spacer(Modifier.height(10.dp))
                            else {
                                val format =
                                    if (block.literal)
                                        Modifier.fillMaxWidth()
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .padding(horizontal = 8.dp)
                                    else Modifier
                                ReadingText(
                                    content,
                                    style,
                                    format.padding(
                                        top = if (heading == null) 1.dp else 12.dp,
                                        bottom = 2.dp,
                                    ),
                                    literal = literal,
                                    color =
                                        if (number == focusLine) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurface,
                                    snapshot = snapshot,
                                    sourcePath = doc.path,
                                    onLink = ::follow,
                                )
                            }
                            if (heading != null) CalendarAction(heading)
                        }
                    }
                }
            }
        }
        ReaderTools(
            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            path = doc.path,
            typeset = typeset,
            fontSize = fontSize,
            hasHeadings = headings.isNotEmpty(),
            browse = browse,
            back = back,
            showOutline = { outline = true },
            changeFont = { size ->
                fontSize = size
                prefs.edit().putInt("fontSize", size).apply()
            },
            switchMode = {
                if (typeset) {
                    val page = web
                    if (page == null) returnToSource() else page.capture { returnToSource() }
                } else {
                    htmlLine =
                        if (useFocus) focusLine
                        else visible.getOrNull(state.firstVisibleItemIndex) ?: line
                    htmlOffset = 0
                    typeset = true
                    modeChanged(true)
                }
            },
            openBrowser = {
                val launchBrowser: () -> Unit = {
                    scope.launch {
                        openTypesetInBrowser(context, snapshot, doc, htmlLine, htmlOffset)
                    }
                }
                web?.capture(launchBrowser) ?: launchBrowser()
            },
        )
    }
}

@Composable
private fun ReaderTools(
    modifier: Modifier,
    path: String,
    typeset: Boolean,
    fontSize: Int,
    hasHeadings: Boolean,
    browse: () -> Unit,
    back: () -> Unit,
    showOutline: () -> Unit,
    changeFont: (Int) -> Unit,
    switchMode: () -> Unit,
    openBrowser: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var chooseFont by remember { mutableStateOf(false) }
    fun runAction(action: () -> Unit) {
        menuOpen = false
        action()
    }
    Box(modifier) {
        FilledTonalIconButton(
            onClick = {
                chooseFont = false
                menuOpen = true
            }
        ) {
            Icon(Icons.Default.MoreVert, contentDescription = "阅读工具")
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            if (chooseFont) {
                for (size in listOf(14, 16, 18, 20, 22, 24, 28)) {
                    DropdownMenuItem(
                        text = {
                            Text(size.toString() + " sp" + if (size == fontSize) " ✓" else "")
                        },
                        onClick = { runAction { changeFont(size) } },
                    )
                }
            } else {
                Text(
                    path,
                    Modifier.widthIn(max = 260.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                HorizontalDivider()
                DropdownMenuItem(text = { Text("仓库目录") }, onClick = { runAction(browse) })
                DropdownMenuItem(
                    text = { Text("文档目录") },
                    enabled = hasHeadings,
                    onClick = { runAction(showOutline) },
                )
                DropdownMenuItem(text = { Text("字号") }, onClick = { chooseFont = true })
                DropdownMenuItem(
                    text = { Text(if (typeset) "Org 原文" else "排版阅读") },
                    onClick = { runAction(switchMode) },
                )
                if (typeset)
                    DropdownMenuItem(text = { Text("浏览器打开") }, onClick = { runAction(openBrowser) })
                DropdownMenuItem(text = { Text("返回") }, onClick = { runAction(back) })
            }
        }
    }
}

private fun ArrayList<Int>.toggled(line: Int) =
    ArrayList(this).apply { if (line in this) remove(element = line) else add(line) }

private fun TextStyle.scaled(factor: Float) =
    copy(fontSize = fontSize * factor, lineHeight = lineHeight * factor)

@Composable
private fun FoldButton(label: String, expanded: Boolean, scale: Float, toggle: () -> Unit) {
    Text(
        (if (expanded) "▾ " else "▸ ") + label,
        Modifier.fillMaxWidth()
            .semantics { stateDescription = if (expanded) "已展开" else "已折叠" }
            .clickable(role = Role.Button, onClick = toggle)
            .padding(vertical = 8.dp),
        style = MaterialTheme.typography.labelMedium.scaled(scale),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DocumentOutline(
    headings: List<Entry>,
    current: Int,
    close: () -> Unit,
    jump: (Entry) -> Unit,
) {
    val active = headings.indexOfLast { it.line <= current }.coerceAtLeast(0)
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Text(
            "目录",
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleLarge,
        )
        val list = rememberLazyListState(active)
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            state = list,
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            itemsIndexed(headings, key = { _, e -> e.line }) { i, e ->
                val title = remember(e.title) { inlineMarkup(e.title).joinToString("") { it.text } }
                Text(
                    title.ifBlank { "第 " + e.line + " 行" },
                    Modifier.fillMaxWidth()
                        .clickable { jump(e) }
                        .padding(
                            start = (20 + 12 * (e.level - 1).coerceIn(0, 6)).dp,
                            end = 16.dp,
                            top = 10.dp,
                            bottom = 10.dp,
                        ),
                    color =
                        if (i == active) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
                    style =
                        if (e.level == 1) MaterialTheme.typography.titleMedium
                        else MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun CalendarAction(entry: Entry) {
    val stamps =
        remember(entry) {
            entry.dates.filter { it.kind in setOf("SCHEDULED", "DEADLINE") }.distinct()
        }
    if (stamps.isEmpty()) return
    var choose by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    fun launch(stamp: Stamp) {
        choose = false
        val event = runCatching { stamp.calendarEvent(ZoneId.systemDefault()) }.getOrNull()
        if (event == null) {
            Toast.makeText(ctx, "日期或时间无效", Toast.LENGTH_SHORT).show()
            return
        }
        val intent =
            Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
                putExtra(CalendarContract.Events.TITLE, entry.title)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.begin)
                event.end?.let { putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it) }
                putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, event.allDay)
                event.recurrence?.let { putExtra(CalendarContract.Events.RRULE, it) }
                entry.props["LOCATION"]?.let {
                    putExtra(CalendarContract.Events.EVENT_LOCATION, it)
                }
            }
        try {
            ctx.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(ctx, "未找到可新增事件的日历应用", Toast.LENGTH_LONG).show()
        }
    }
    TextButton(onClick = { if (stamps.size == 1) launch(stamps.single()) else choose = true }) {
        Text("添加到日历")
    }
    if (choose)
        AlertDialog(
            onDismissRequest = { choose = false },
            title = { Text("选择要添加的日期") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (stamp in stamps) TextButton(onClick = { launch(stamp) }) {
                        Text(
                            listOfNotNull(
                                    if (stamp.kind == "DEADLINE") "截止" else "计划",
                                    stamp.date.toString(),
                                    stamp.time,
                                )
                                .joinToString(" · ")
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choose = false }) { Text("取消") } },
        )
}
