package dev.orgagenda

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import dev.orgagenda.core.*
import java.time.ZoneId

@Composable
internal fun Source(
    documents: List<Document>,
    doc: Document,
    line: Int,
    open: (Location) -> Unit,
    back: () -> Unit,
) {
    val context = LocalContext.current
    val lines = remember(doc) { doc.raw.lines() }
    val blocks = remember(doc) { readerBlocks(lines) }
    val headings = remember(doc) { doc.entries.filter { it.level > 0 }.associateBy { it.line } }
    var expanded by rememberSaveable {
        mutableStateOf(
            arrayListOf<Int>().apply {
                blocks
                    .find { it.metadata != null && line > it.first && line <= it.last }
                    ?.let { add(it.first) }
            }
        )
    }
    val visible =
        remember(blocks, expanded) {
            buildList {
                for (block in blocks) {
                    add(block.first)
                    if (block.metadata == null || block.first in expanded)
                        addAll(block.first + 1..block.last)
                }
            }
        }
    val byLine =
        remember(blocks) { blocks.flatMap { b -> (b.first..b.last).map { it to b } }.toMap() }
    val state = rememberLazyListState(visible.indexOf(line).coerceAtLeast(0))
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        TextButton(onClick = back) { Text("返回") }
        Text(
            doc.path,
            Modifier.weight(1f).padding(8.dp),
            style = MaterialTheme.typography.labelLarge,
        )
    }
    HorizontalDivider()
    LazyColumn(state = state, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        items(visible, key = { it }) { number ->
            val block = byLine.getValue(number)
            val meta = block.metadata
            val heading = headings[number]
            Column(Modifier.fillMaxWidth()) {
                if (number == block.first && meta != null) {
                    val isOpen = number in expanded
                    Text(
                        (if (isOpen) "▾ " else "▸ ") +
                            meta +
                            " · " +
                            (block.last - block.first + 1) +
                            " 行",
                        Modifier.fillMaxWidth()
                            .clickable {
                                expanded =
                                    ArrayList(expanded).apply {
                                        if (isOpen) remove(element = number) else add(number)
                                    }
                            }
                            .padding(vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (meta == null || block.first in expanded) {
                    val raw = lines[number - 1]
                    val content = if (heading == null) raw else raw.trimStart('*').trimStart()
                    val style =
                        when {
                            heading != null && heading.level == 1 ->
                                MaterialTheme.typography.titleLarge
                            heading != null -> MaterialTheme.typography.titleMedium
                            meta != null || block.literal ->
                                MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace
                                )
                            else -> MaterialTheme.typography.bodyLarge
                        }
                    if (content.isBlank()) Spacer(Modifier.height(10.dp))
                    else {
                        val linkStyle =
                            TextLinkStyles(
                                SpanStyle(
                                    color = MaterialTheme.colorScheme.primary,
                                    textDecoration = TextDecoration.Underline,
                                )
                            )
                        val annotated = buildAnnotatedString {
                            var pos = 0
                            if (!block.literal)
                                for (link in orgLink.findAll(content)) {
                                    append(content.substring(pos, link.range.first))
                                    val target = link.groupValues[1]
                                    withLink(
                                        LinkAnnotation.Clickable(target, linkStyle) {
                                            val to = resolveOrgLink(documents, doc, target)
                                            if (to != null) open(to)
                                            else
                                                Toast.makeText(
                                                        context,
                                                        "仓库中找不到链接目标或暂不支持该链接",
                                                        Toast.LENGTH_SHORT,
                                                    )
                                                    .show()
                                        }
                                    ) {
                                        append(link.groupValues[2].ifEmpty { target })
                                    }
                                    pos = link.range.last + 1
                                }
                            append(content.substring(pos))
                        }
                        SelectionContainer {
                            Text(
                                annotated,
                                Modifier.padding(
                                    top = if (heading == null) 1.dp else 12.dp,
                                    bottom = 2.dp,
                                ),
                                style = style,
                                color =
                                    if (number == line && heading != null)
                                        MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    if (heading != null) CalendarAction(heading)
                }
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
