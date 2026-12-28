package cn.jkp.qingji.ui.ledger

import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.deletion.DeleteBar
import cn.jkp.qingji.ui.components.deletion.Header
import cn.jkp.qingji.ui.components.deletion.Selection
import cn.jkp.qingji.ui.components.deletion.Entry
import cn.jkp.qingji.ui.components.deletion.rememberDeletion
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.R
import cn.jkp.qingji.data.ledger.*
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.ledger.*
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.barTitle
import cn.jkp.qingji.ui.theme.compactBarTitle
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import cn.jkp.qingji.requireAppContainer

@Composable
fun LedgerScreen(
    modifier: Modifier = Modifier,
    manual: Boolean = true,
    categoryMode: Boolean = false,
    suppliedRepository: LedgerRepository? = null,
    onClose: () -> Unit = {},
    openEntryId: Long? = null,
) {
    val repo = suppliedRepository ?: requireAppContainer().ledger
    val deletion = rememberDeletion(if (categoryMode) repo.labelDeletions else repo.deletions)
    val scope = rememberCoroutineScope()
    val state = remember(repo, scope) { LedgerState(repo, scope) }
    var readError by remember { mutableStateOf<String?>(null) }
    val categories by remember(repo) { repo.observeCategories().catch { readError = "类别读取失败，请返回重试" } }.collectAsState(initial = emptyList())
    val categoryNames = remember(categories) { categories.associate { it.id to it.name } }
    val calendar = rememberLedgerCalendar()
    val current = calendar.month
    val zone = calendar.zone
    val today = calendar.today
    var monthText by rememberSaveable { mutableStateOf(current.toString()) }
    var lastCurrent by rememberSaveable { mutableStateOf(current.toString()) }
    LaunchedEffect(current) {
        if (monthText == lastCurrent) monthText = current.toString()
        lastCurrent = current.toString()
    }
    val selection = remember(monthText, categoryMode) { Selection() }
    val month = YearMonth.parse(monthText)
    val (start, end) = monthBounds(month, zone)
    // 月份切换时重建收集状态，避免旧月日期和新月页头同屏。分组和原始行一起发布。
    val frame = key(repo, start, end, zone) {
        remember {
            repo.observeEntries(start, end)
                .map { LedgerFrame(it, ledgerDays(it, zone)) }
                .flowOn(Dispatchers.Default)
                .catch { readError = "账目读取失败，请返回重试" }
        }.collectAsState(initial = null).value
    }
    val entries = frame?.entries
    val daySections = frame?.days.orEmpty()
    val totals = key(repo, start, end) {
        remember { repo.observeTotals(start, end).catch { readError = "统计读取失败，请返回重试" } }
            .collectAsState(initial = LedgerTotals()).value
    }
    // Statistics live on their own page: one month for the list, its own range for the chart.
    var statsOpen by rememberSaveable { mutableStateOf(false) }
    var focusDay by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(entries, daySections, focusDay) {
        val day = focusDay?.let(LocalDate::parse) ?: return@LaunchedEffect
        if (entries == null) return@LaunchedEffect
        // A single fixed item (the three-number summary) precedes the day sections.
        groupedDaySectionIndex(daySections.map { it.first to it.second.size }, day, base = 1)
            ?.let { listState.animateScrollToItem(it) }
        focusDay = null
    }
    var editor by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var originalTime by rememberSaveable { mutableLongStateOf(0L) }
    var type by rememberSaveable { mutableStateOf("expense") }
    var refund by rememberSaveable { mutableStateOf(false) }
    var amount by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable { mutableLongStateOf(0) }
    var title by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf("") }
    var time by rememberSaveable { mutableStateOf("") }
    var inputError by rememberSaveable { mutableStateOf<String?>(null) }
    fun open(entry: LedgerEntryEntity?) {
        val occurred = Instant.ofEpochMilli(entry?.occurredTime ?: SystemTimeProvider.nowMillis()).atZone(zone)
        editingId = entry?.id; originalTime = occurred.toInstant().toEpochMilli()
        type = entry?.entryType ?: "expense"; refund = entry?.isRefund ?: false
        amount = entry?.let { money(it.amountFen) }.orEmpty()
        categoryId = entry?.categoryId ?: categories.firstOrNull { !it.isDeleted }?.id ?: 0
        title = entry?.title.orEmpty()
        note = entry?.note.orEmpty(); date = occurred.toLocalDate().toString()
        time = occurred.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))
        inputError = null; state.clearError(); editor = true
    }
    // 从搜索结果按 ID 打开时只有这一笔：关掉编辑器就回到搜索，而不是退回账单列表。
    fun closeEditor() {
        if (openEntryId != null) onClose() else editor = false
    }
    fun save(input: LedgerInput) {
        inputError = null
        state.perform {
            repo.save(editingId, input)
            if (!statsOpen) monthText = currentMonth(input.occurredTime, zone).toString()
            closeEditor()
        }
    }
    var missing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(openEntryId) {
        val id = openEntryId ?: return@LaunchedEffect
        val entry = repo.findEntry(id)
        if (entry == null) missing = true else if (!editor) open(entry)
    }
    val statsState = if (statsOpen) rememberSaveableStateHolder() else null
    BackHandler(statsOpen && !editor) { statsOpen = false }
    BackHandler(editor && editingId == null) { if (!state.busy) closeEditor() }
    // Same nested handlers as the system gesture: the editor and the stats page close before the
    // whole bill page does.
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val entryId = editingId
    if (editor && entryId != null && !missing) {
        LedgerDetailEditor(
            original = LedgerInput(type, refund, amount, categoryId, note, originalTime, title),
            categories = categories,
            busy = state.busy,
            onClose = ::closeEditor,
            onSave = ::save,
            onDelete = { deletion.request(entryId, ::closeEditor) },
            modifier = modifier,
            message = readError ?: state.error,
        )
        return
    }
    val showingList = !editor && !statsOpen && openEntryId == null
    Column(modifier.fillMaxWidth()) {
        if (selection.active) {
            selection.Header(remember(entries, categories, categoryMode) {
                if (categoryMode) categories.filterNot { it.isDeleted }.mapTo(linkedSetOf()) { it.id }
                else entries.orEmpty().mapTo(linkedSetOf()) { it.id }
            })
        } else if (categoryMode) {
            QingjiTopBar(
                "记账类别管理",
                navigation = { QingjiBackButton(onClose) },
                actions = { if (manual) selection.Entry(enabled = !state.busy && categories.any { !it.isDeleted }) },
            )
        } else QingjiTopBar(
            title = when {
                statsOpen -> "统计"
                else -> "账单"
            },
            titleStyle = if (showingList) MaterialTheme.typography.compactBarTitle else MaterialTheme.typography.barTitle,
            navigation = {
                QingjiBackButton {
                    if (backDispatcher != null) backDispatcher.onBackPressed() else onClose()
                }
            },
            actions = {
                if (manual && showingList) {
                    selection.Entry(
                        enabled = !state.busy && !entries.isNullOrEmpty(),
                        textStyle = MaterialTheme.typography.labelLarge,
                        label = "选择",
                    )
                }
                if (showingList) IconButton(onClick = { statsOpen = true }) {
                    Box(
                        modifier = Modifier.size(34.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(11.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_stats),
                            contentDescription = "统计",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
        )
        (readError ?: inputError ?: state.error)?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = QingjiSpacing.PageHorizontal, vertical = QingjiSpacing.GapSm)) }
        when {
            categoryMode -> LedgerCategoryPane(
                categories = categories,
                busy = state.busy,
                onAddCategory = { name, onAdded -> state.perform { repo.addCategory(name); onAdded() } },
                onRenameCategory = { id, name -> state.perform { repo.renameCategory(id, name) } },
                selection = selection,
                onDeleteCategory = { id -> deletion.request(id) {} },
                modifier = Modifier.weight(1f),
            )
            missing -> LedgerMissingView(onClose, Modifier.weight(1f))
            editor -> {
                Box(Modifier.weight(1f)) {
                    LedgerEditor(type, refund, amount, categoryId, title, note, date, time, categories, null, state.busy,
                        { type = it }, { refund = it }, { amount = it }, { categoryId = it },
                        { title = it }, { note = it }, { date = it }, { time = it },
                        onSave = ::save, onInvalid = { inputError = it })
                }
            }
            statsState != null -> statsState.SaveableStateProvider("statistics") {
                LedgerStatsScreen(
                    repo = repo,
                    categoryNames = categoryNames,
                    onOpenDay = { day ->
                        monthText = YearMonth.from(day).toString()
                        statsOpen = false
                        focusDay = day.toString()
                    },
                    onOpenEntry = ::open,
                    modifier = Modifier.weight(1f),
                )
            }
            else -> LedgerEntryListPane(
                selection = selection,
                month = month,
                totals = totals,
                entries = entries,
                daySections = daySections,
                categoryNames = categoryNames,
                zone = zone,
                listState = listState,
                currentMonth = current,
                onMonthChange = { target ->
                    if (target != month) {
                        focusDay = null
                        monthText = target.toString()
                        listState.requestScrollToItem(0)
                    }
                },
                onOpenEntry = { open(it) },
                onNewEntry = { if (!state.busy) open(null) },
                modifier = Modifier.weight(1f),
            )
        }
        if (manual) selection.DeleteBar(deletion)
    }
}
