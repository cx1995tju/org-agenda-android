package dev.orgagenda

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.orgagenda.core.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.*

class AgendaModel(application: Application) : AndroidViewModel(application) {
    private val repo = Repository(application)
    var snapshot by mutableStateOf<Snapshot?>(null)
        private set

    var busy by mutableStateOf(false)
        private set

    var message by mutableStateOf("")
    var key by mutableStateOf("")
        private set

    init {
        run { snapshot = withContext(Dispatchers.IO) { repo.restore() } }
    }

    private fun run(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        viewModelScope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.localizedMessage ?: "操作失败"
            } finally {
                busy = false
            }
        }
    }

    fun keyFor(url: String) = run { key = withContext(Dispatchers.IO) { repo.publicKey(url) } }

    fun clearKey() {
        key = ""
    }

    fun sync(url: String) = run {
        snapshot = withContext(Dispatchers.IO) { repo.refresh(url) }
        message = "已更新"
    }
}

class MainActivity : ComponentActivity() {
    private val model: AgendaModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface { AgendaApp(model) } } }
    }
}

@Composable
internal fun Pick(
    selected: String,
    choices: List<String>,
    modifier: Modifier = Modifier,
    change: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            Text(
                selected,
                Modifier.weight(1f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(" ▾")
        }
        DropdownMenu(expanded, { expanded = false }) {
            choices.forEach {
                DropdownMenuItem(
                    text = { Text(it) },
                    onClick = {
                        expanded = false
                        change(it)
                    },
                )
            }
        }
    }
}

@Composable
private fun Connection(model: AgendaModel, exit: () -> Unit) {
    var url by rememberSaveable { mutableStateOf(model.snapshot?.url.orEmpty()) }
    val clipboard = LocalClipboardManager.current
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("连接 GitHub 仓库", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            url,
            {
                url = it
                model.clearKey()
            },
            enabled = !model.busy,
            label = { Text("SSH 地址") },
            placeholder = { Text("git@github.com:owner/repo.git") },
            singleLine = true,
        )
        Button(onClick = { model.keyFor(url) }, enabled = !model.busy && url.isNotBlank()) {
            Text("显示部署公钥")
        }
        if (model.key.isNotEmpty()) {
            Text("在仓库 Settings → Deploy keys 添加此公钥，保留只读权限。")
            SelectionContainer { Text(model.key, style = MaterialTheme.typography.bodySmall) }
            TextButton(onClick = { clipboard.setText(AnnotatedString(model.key)) }) { Text("复制公钥") }
        }
        Button(onClick = { model.sync(url) }, enabled = !model.busy && url.isNotBlank()) {
            Text("拉取仓库")
        }
        if (model.snapshot != null) TextButton(onClick = exit) { Text("查看 Agenda") }
        if (model.busy) LinearProgressIndicator()
        if (model.message.isNotBlank()) Text(model.message)
    }
}

private fun shift(from: LocalDate, span: String, direction: Long, days: Int) =
    when (span) {
        "周" -> from.plusWeeks(direction)
        "月" -> from.plusMonths(direction)
        "年" -> from.plusYears(direction)
        "自定" -> from.plusDays(days * direction)
        else -> from.plusDays(direction)
    }

private fun start(day: LocalDate, span: String) =
    when (span) {
        "周" -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        "月" -> day.withDayOfMonth(1)
        "年" -> day.withDayOfYear(1)
        else -> day
    }

@Composable
private fun AgendaApp(model: AgendaModel) {
    val snapshot = model.snapshot
    var connection by rememberSaveable { mutableStateOf(false) }
    val screens = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    if (connection || snapshot == null) {
        BackHandler(connection && snapshot != null) { connection = false }
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Connection(model) { connection = false }
        }
        return
    }
    screens.SaveableStateProvider(snapshot.url) {
        RepositoryScreen(model, snapshot) { connection = true }
    }
}

@Composable
private fun RepositoryScreen(model: AgendaModel, snapshot: Snapshot, connect: () -> Unit) {
    var fileQuery by rememberSaveable { mutableStateOf("") }
    var directory by rememberSaveable { mutableStateOf("") }
    var paths by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var lines by rememberSaveable { mutableStateOf(arrayListOf<Int>()) }
    var typesetOnOpen by rememberSaveable { mutableStateOf(false) }
    var fromDrawer by rememberSaveable { mutableStateOf(false) }
    var session by rememberSaveable { mutableIntStateOf(0) }
    val readers = key(session) { androidx.compose.runtime.saveable.rememberSaveableStateHolder() }
    val agenda = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val listState = rememberLazyListState()
    // Returning from a file restores the drawer as the current destination.
    var drawerVisit by rememberSaveable { mutableIntStateOf(0) }
    val drawer = key(drawerVisit) {
        rememberDrawerState(if (drawerVisit == 0) DrawerValue.Closed else DrawerValue.Open)
    }
    val scope = rememberCoroutineScope()
    fun showDrawer() {
        scope.launch { drawer.open() }
    }
    fun closeDrawer() {
        scope.launch { drawer.close() }
    }
    fun open(location: Location) {
        paths = ArrayList(paths + location.path)
        lines = ArrayList(lines + location.line)
        if (fileQuery.isBlank()) directory = location.path.substringBeforeLast('/', "")
    }
    fun resetReaders() {
        paths = arrayListOf()
        lines = arrayListOf()
        session++
        fromDrawer = false
    }
    fun back() {
        if (drawer.isOpen) {
            closeDrawer()
            return
        }
        readers.removeState(paths.size)
        paths = ArrayList(paths.dropLast(1))
        lines = ArrayList(lines.dropLast(1))
        if (paths.isNotEmpty()) {
            if (fileQuery.isBlank()) directory = paths.last().substringBeforeLast('/', "")
        }
        else if (fromDrawer) {
            fromDrawer = false
            drawerVisit++
        }
    }
    BackHandler(drawer.isOpen || paths.isNotEmpty()) { back() }
    val folder =
        remember(snapshot, directory) {
            generateSequence(directory) {
                    if (it.isEmpty()) null else it.substringBeforeLast('/', "")
                }
                .first { it.isEmpty() || snapshot.files[it]?.kind == ItemKind.DIRECTORY }
        }
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        modifier = Modifier.fillMaxSize().systemBarsPadding().imePadding(),
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.widthIn(max = 408.dp).fillMaxWidth(0.88f),
                windowInsets = WindowInsets(0),
            ) {
                Directory(
                    snapshot,
                    folder,
                    drawer.isOpen,
                    fileQuery,
                    { fileQuery = it },
                    { directory = it },
                    { path ->
                        resetReaders()
                        fromDrawer = true
                        open(Location(path, 1))
                        closeDrawer()
                    },
                    {
                        resetReaders()
                        closeDrawer()
                    },
                )
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            val path = paths.lastOrNull()
            val file = snapshot.files[path]
            val source =
                remember(snapshot, path) { snapshot.documents.firstOrNull { it.path == path } }
            if (source != null || file != null) {
                readers.SaveableStateProvider(paths.size) {
                    if (source != null)
                        Source(
                            snapshot,
                            source,
                            lines.last(),
                            ::open,
                            ::back,
                            ::showDrawer,
                            typesetOnOpen,
                        ) {
                            typesetOnOpen = it
                        }
                    else FilePreview(snapshot, requireNotNull(file), ::back, ::showDrawer)
                }
            } else {
                agenda.SaveableStateProvider("agenda") {
                    Browser(snapshot, model, listState, connect, ::showDrawer, ::open)
                }
            }
        }
    }
}

private data class AgendaDisplay(
    val sections: List<Section<AgendaLine>>,
    val availableNames: Set<String>,
)

@Composable
private fun Browser(
    snapshot: Snapshot,
    model: AgendaModel,
    state: LazyListState,
    connect: () -> Unit,
    browse: () -> Unit,
    open: (Location) -> Unit,
) {
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            today = LocalDate.now()
            delay(15000)
        }
    }
    var view by rememberSaveable { mutableStateOf("Agenda") }
    var span by rememberSaveable { mutableStateOf("周") }
    var offset by rememberSaveable { mutableStateOf("") }
    var number by rememberSaveable { mutableStateOf("7") }
    val days = number.toIntOrNull()?.coerceIn(1, 366) ?: 7
    val from = offset.takeIf(String::isNotEmpty)?.let(LocalDate::parse) ?: start(today, span)
    val until = shift(from, span, 1, days)
    var jump by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("") }
    var appliedFilter by rememberSaveable { mutableStateOf("") }
    var filterError by remember { mutableStateOf("") }
    var showFilter by rememberSaveable { mutableStateOf(false) }
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("views", 0)
    var blocks by remember {
        mutableStateOf(
            prefs.getString("blocks", "Agenda,NEXT,WAITING").orEmpty().split(',').toSet()
        )
    }
    var opportunityTags by remember {
        mutableStateOf(
            prefs.getStringSet("opportunityTags", null)?.toSet() ?: defaultOpportunityTags
        )
    }
    var configureTags by rememberSaveable { mutableStateOf(false) }
    var filterFocused by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(prefs.customViews()) }
    val selected = custom.find { it.name == view }
    var manage by rememberSaveable { mutableStateOf(false) }
    var chooseBlocks by remember { mutableStateOf(false) }
    val entries = remember(snapshot) { snapshot.documents.flatMap { it.entries } }
    val names =
        remember(entries) {
            buildSet {
                for (entry in entries) {
                    addAll(entry.filterTags)
                    add(entry.category)
                }
            }
        }
    val result by
        produceState<Result<AgendaDisplay>?>(
            null,
            snapshot,
            view,
            query,
            appliedFilter,
            span,
            from,
            until,
            today,
            blocks,
            selected,
            opportunityTags,
        ) {
            value = null
            value =
                withContext(Dispatchers.Default) {
                    runCatching {
                        val keep = compileQuery(appliedFilter, true, names, today)
                        val available = mutableSetOf<String>()
                        fun sections(
                            v: String,
                            term: String = query,
                            blockFilter: String = "",
                        ): List<Section<AgendaLine>> {
                            val blockMatches = compileQuery(blockFilter, true, names, today)
                            fun include(entry: Entry): Boolean {
                                if (!blockMatches(entry)) return false
                                available.add(entry.category)
                                available.addAll(entry.filterTags)
                                return keep(entry)
                            }
                            return when (v) {
                                "Agenda" ->
                                    calendar(
                                        entries,
                                        from,
                                        until,
                                        today,
                                        span == "月" || span == "年",
                                        ::include,
                                    )
                                "工时报表" -> clockSections(entries, from, until, ::include)
                                else ->
                                    listOf(
                                        Section(
                                            v,
                                            agendaOutline(
                                                entries,
                                                v,
                                                term,
                                                today,
                                                opportunityTags,
                                                ::include,
                                            ),
                                        )
                                    )
                            }
                        }
                        val sections =
                            when {
                                selected != null ->
                                    selected.blocks.flatMap { block ->
                                        sections(block.type, block.query, block.filter)
                                    }
                                view == "组合视图" ->
                                    views.filter { it in blocks }.flatMap { sections(it) }
                                else -> sections(view)
                            }
                        AgendaDisplay(sections, available)
                    }
                }
        }
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            RepositoryMenuButton(browse)
            Pick(
                when (view) {
                    nextActive -> "2 种状态"
                    fourStates -> "4 种状态"
                    opportunities -> "机会"
                    else -> view
                },
                views + custom.map { it.name } + manageViews,
                Modifier.weight(1f, fill = false),
            ) {
                if (it == manageViews) manage = true
                else if (view != it) {
                    view = it
                    state.requestScrollToItem(0)
                }
            }
            TextButton(onClick = { model.sync(snapshot.url) }, enabled = !model.busy) { Text("刷新") }
            TextButton(onClick = { showFilter = !showFilter }) { Text("过滤") }
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                snapshot.url.substringAfter(':').removeSuffix(".git") +
                    " · " +
                    snapshot.revision.take(8),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
            )
            TextButton(onClick = connect) { Text("连接设置") }
        }
        if (model.busy) LinearProgressIndicator()
        if (model.message.isNotEmpty())
            Text(model.message, style = MaterialTheme.typography.labelMedium)
        if (showFilter || filter.isNotBlank()) {
            fun updateFilter(input: String) {
                filter = input
                val error =
                    runCatching { compileQuery(input, true, names, today) }.exceptionOrNull()
                filterError = error?.localizedMessage.orEmpty()
                if (error == null) appliedFilter = input
            }
            OutlinedTextField(
                filter,
                ::updateFilter,
                modifier = Modifier.onFocusChanged { filterFocused = it.isFocused },
                label = { Text("结果过滤") },
                isError = filterError.isNotBlank(),
                singleLine = true,
            )
            if (filterFocused) {
                val available = result?.getOrNull()?.availableNames.orEmpty()
                val suggestions =
                    remember(filter, available) { filterCompletions(filter, available) }
                if (suggestions.isNotEmpty())
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(suggestions) { name ->
                            AssistChip(onClick = { updateFilter(name) }, label = { Text(name) })
                        }
                    }
            }
        }
        if (filterError.isNotBlank()) Text(filterError, style = MaterialTheme.typography.labelSmall)
        if (view in listOf("关键词搜索", "标签／属性／状态"))
            OutlinedTextField(query, { query = it }, label = { Text(view) }, singleLine = true)
        if (view == "组合视图") TextButton(onClick = { chooseBlocks = true }) { Text("选择视图区块") }
        if (
            view in listOf("Agenda", "工时报表", "组合视图") ||
                selected?.blocks?.any { it.type in setOf("Agenda", "工时报表") } == true
        ) {
            Row {
                Pick(span, listOf("日", "周", "月", "年", "自定")) {
                    span = it
                    offset = start(from, it).toString()
                }
                TextButton(onClick = { offset = shift(from, span, -1, days).toString() }) {
                    Text("上一页")
                }
                TextButton(onClick = { offset = "" }) { Text("今天") }
                TextButton(onClick = { offset = until.toString() }) { Text("下一页") }
            }
            if (span == "自定")
                OutlinedTextField(
                    number,
                    { number = it.filter(Char::isDigit).take(3) },
                    label = { Text("天数（1–366）") },
                    singleLine = true,
                )
            TextButton(onClick = { jump = true }) {
                Text(from.toString() + " 至 " + until.minusDays(1))
            }
        }
    }
    if (configureTags) {
        OpportunitySettings(opportunityTags, { configureTags = false }) { updated ->
            prefs.edit().putStringSet("opportunityTags", updated).apply()
            opportunityTags = updated
            configureTags = false
        }
    }
    if (manage)
        ViewManager(custom, names, { manage = false }) { updated, oldName, newName ->
            prefs.storeViews(updated)
            custom = updated
            if (newName != null) view = newName else if (view == oldName) view = "Agenda"
            manage = false
        }
    if (jump) {
        var date by remember { mutableStateOf(from.toString()) }
        val target = runCatching { LocalDate.parse(date) }.getOrNull()
        AlertDialog(
            onDismissRequest = { jump = false },
            title = { Text("跳到日期") },
            text = {
                OutlinedTextField(
                    date,
                    { date = it },
                    label = { Text("YYYY-MM-DD") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        offset = target.toString()
                        jump = false
                    },
                    enabled = target != null,
                ) {
                    Text("前往")
                }
            },
        )
    }
    if (chooseBlocks)
        AlertDialog(
            onDismissRequest = { chooseBlocks = false },
            title = { Text("组合视图") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    views
                        .filterNot { it in listOf("组合视图", "关键词搜索", "标签／属性／状态") }
                        .forEach { name ->
                            Row {
                                Checkbox(
                                    name in blocks,
                                    { checked ->
                                        blocks = if (checked) blocks + name else blocks - name
                                        prefs
                                            .edit()
                                            .putString("blocks", blocks.joinToString(","))
                                            .apply()
                                    },
                                )
                                Text(name, Modifier.padding(12.dp))
                            }
                        }
                }
            },
            confirmButton = { TextButton(onClick = { chooseBlocks = false }) { Text("完成") } },
        )
    val sections = result?.getOrNull()?.sections.orEmpty()
    if (result == null) LinearProgressIndicator()
    result?.exceptionOrNull()?.let { Text(it.localizedMessage ?: "表达式有误", Modifier.padding(12.dp)) }
    if (result?.isSuccess == true && sections.all { it.rows.isEmpty() })
        Text("没有匹配条目", Modifier.padding(12.dp))
    LazyColumn(state = state, contentPadding = PaddingValues(12.dp)) {
        sections.forEach { section ->
            item {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(
                        section.name,
                        Modifier.weight(1f).padding(vertical = 8.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (view == opportunities) {
                        TextButton(onClick = { configureTags = true }) { Text("设置机会标签") }
                    }
                }
            }
            items(section.rows) { row ->
                when (row) {
                    is OutlineRow -> AgendaOutlineItem(row, open)
                    is Row -> AgendaItem(row, open)
                }
            }
        }
    }
}

@Composable
private fun AgendaItem(row: Row, open: (Location) -> Unit) {
    val e = row.entry
    Column(
        Modifier.fillMaxWidth()
            .clickable { open(Location(e.path, e.line)) }
            .padding(vertical = 8.dp)
    ) {
        Text(e.agendaTitle())
        Text(
            (listOf(row.label, e.category) + e.tags.map { "#" + it })
                .filter(String::isNotBlank)
                .joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    HorizontalDivider()
}

@Composable
private fun AgendaOutlineItem(row: OutlineRow, open: (Location) -> Unit) {
    val target = row.target
    val category = row.depth == 0
    val path = row.entry?.level == 0 || row.entry == null
    val tags = row.entry?.tags.orEmpty()
    val action = if (target == null) Modifier else Modifier.clickable { open(target) }
    Column(
        Modifier.fillMaxWidth()
            .then(action)
            .padding(
                start = (row.depth.coerceAtMost(8) * 12).dp,
                top = if (category) 12.dp else 7.dp,
                bottom = 7.dp,
            )
    ) {
        Text(
            row.title,
            style =
                when {
                    category -> MaterialTheme.typography.titleMedium
                    path -> MaterialTheme.typography.labelLarge
                    else -> MaterialTheme.typography.bodyLarge
                },
            color =
                when {
                    path && target != null -> MaterialTheme.colorScheme.primary
                    path && !category -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.onSurface
                },
        )
        if (tags.isNotEmpty())
            Text(
                tags.joinToString(" · ") { "#$it" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
    }
}

@Composable
private fun OpportunitySettings(
    current: Set<String>,
    close: () -> Unit,
    save: (Set<String>) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf(current.joinToString(" ")) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("设置机会标签") },
        text = {
            Column {
                OutlinedTextField(
                    input,
                    { input = it },
                    label = { Text("标签") },
                    supportingText = { Text("用空格或冒号分隔，匹配任一标签。留空可清空清单。") },
                    maxLines = 4,
                )
                TextButton(onClick = { input = defaultOpportunityTags.joinToString(" ") }) {
                    Text("恢复默认")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { save(tags(input).mapTo(linkedSetOf()) { it.lowercase() }) }) {
                Text("保存")
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}
