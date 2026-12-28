package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.ui.tasks.week.CalendarHeader
import cn.jkp.qingji.ui.components.deletion.DeleteController
import cn.jkp.qingji.ui.components.deletion.Selection
import cn.jkp.qingji.ui.components.deletion.Header
import cn.jkp.qingji.ui.components.deletion.DeleteBar
import cn.jkp.qingji.ui.components.deletion.rememberDeletion
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.time.SystemTimeProvider
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun TasksScreen(
    state: TasksState,
    modifier: Modifier = Modifier,
    tasks: List<TaskSample> = state.tasks,
    /** 首次数据尚未到达：不渲染空态块，避免切标签时先闪一帧「全部处理完了」。 */
    loading: Boolean = false,
    daily: TasksDerivedState? = null,
    onCreate: (() -> Unit)? = null,
    onEdit: ((TaskSample) -> Unit)? = null,
    onEditPage: ((TaskSample) -> Unit)? = onEdit,
    onRename: suspend (TaskSample, String) -> Boolean = { task, title -> state.update(task.copy(title = title)); true },
    onInlineEditingChange: (Boolean) -> Unit = {},
    onUpdate: (TaskSample) -> Unit = state::update,
    controller: DeleteController? = null,
    onSelecting: (Boolean) -> Unit = {},
    onDelete: suspend (TaskSample) -> Boolean = { state.remove(it); true },
    onRestore: suspend (TaskSample) -> Boolean = { state.restore(it); true },
    /** 推迟全部逾期到今天；返回推迟条数，失败返回 -1。 */
    onPostpone: (suspend () -> Int)? = null,
    /** 撤销最近一次批量推迟。 */
    onUndoPostponeAll: (suspend () -> Boolean)? = null,
    /** 推迟单条待办到指定日期（及可选时刻）；成功返回撤销回调，失败返回 null。 */
    onPostponeOne: (suspend (TaskSample, LocalDate, String?, Boolean) -> (suspend () -> Boolean)?)? = null,
    /** 从通知等深链进入时要定位的待办：切到它所在的标签，不打开编辑页。 */
    focusTaskId: Long? = null,
    onFocusHandled: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    weekContent: (@Composable (CalendarHeader) -> Unit)? = null,
    today: LocalDate = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(ZoneId.systemDefault()).toLocalDate(),
) {
    val uiState = rememberTasksUiState()
    var weekVisible by rememberSaveable { mutableStateOf(false) }
    val tabs = remember { listOf("doing", "over", "done") }
    val pager = rememberPagerState { tabs.size }
    fun selectTab(tab: String) = pager.requestScrollToPage(tabs.indexOf(tab))
    var detailId by uiState::detailId
    var view by uiState::view
    var toggledSections by uiState::toggledSections
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val editor = rememberTaskInlineEditor()
    var previewId by rememberSaveable { mutableStateOf<Long?>(null) }
    var viewportHeight by remember { mutableIntStateOf(0) }
    val actions = TaskListActions(scope, today, onPostpone, onUndoPostponeAll, onPostponeOne, uiState)
    val selection = remember { Selection() }
    val deletion = controller ?: rememberDeletion(sampleDeletions(tasks, onDelete, onRestore))
    DisposableEffect(selection.active) {
        onSelecting(selection.active)
        onDispose { onSelecting(false) }
    }
    fun remove(task: TaskSample) = deletion.request(task.id) { detailId = null }
    LaunchedEffect(uiState.reveal) {
        if (uiState.reveal != null) {
            weekVisible = false
            selection.close()
            view = "日"
            selectTab("doing")
        }
    }
    val postponeOptions = remember(today) { postponeQuickOptions(today) }
    LaunchedEffect(pager.settledPage) { editor.openTaskId = null }
    LaunchedEffect(editor.inlineTaskId) { onInlineEditingChange(editor.inlineTaskId != null) }
    // 定位一次性消费：数据就绪后按行判标签，并复位会藏住该待办的抽屉视图与搜索词。
    LaunchedEffect(focusTaskId, tasks) {
        val id = focusTaskId ?: return@LaunchedEffect
        selection.close()
        weekVisible = false
        taskTab(tasks.firstOrNull { it.id == id })?.let { target ->
            selectTab(target)
            view = "日"
        }
        onFocusHandled()
    }
    // 筛选、计数与分节只在 tasks / view 变化时重算；编辑、折叠、弹窗等重组直接复用。
    val derived = if (view == "日" && daily != null) daily else remember(tasks, view) { deriveTasksState(tasks, "", view) }
    val overdue = derived.overdue
    val doneRows = derived.doneRows
    val doingTotal = derived.doingTotal
    val mainSections = derived.mainSections
    val mainGroupsBySection = derived.mainGroupsBySection
    val laterGroups = derived.laterGroups
    val doingLayout = derived.doingLayout
    val anchoredEmptySections = derived.anchoredEmptySections
    fun update(task: TaskSample) = onUpdate(task)
    BackHandler(enabled = editor.inlineTaskId != null && !editor.inlineSaving) { editor.closeInline() }

    @Composable
    fun ListRow(task: TaskSample, completed: Boolean = false, allowPostpone: Boolean = false) {
        if (selection.active) { SelectedTaskRow(selection, task); return }
        val canPostpone = allowPostpone && onPostponeOne != null
        fun openPage(open: ((TaskSample) -> Unit)?) {
            if (editor.inlineTaskId != null) editor.pauseInline()
            else if (open != null) open(task) else detailId = task.id
        }
        TaskRow(
            task = task,
            onFullText = { previewId = task.id },
            viewportHeight = if (editor.inlineTaskId == task.id) viewportHeight else 0,
            onToggle = {
                when {
                    completed -> update(task.copy(done = false, checkedSlots = emptySet()))
                    task.slots.isNotEmpty() -> detailId = task.id
                    else -> update(task.copy(done = true))
                }
            },
            onDelete = { remove(task) },
            onEditPage = { openPage(onEditPage) },
            active = editor.openTaskId == task.id,
            onActiveChange = { editor.openTaskId = if (it) task.id else null },
            onBounds = { editor.taskBounds[task.id] = it },
            editingText = editor.inlineText.takeIf { editor.inlineTaskId == task.id },
            onOutsideTap = editor::pauseInline,
            onDone = { scope.launch { editor.finishInline(tasks, snackbar, onRename) } },
            postponeOptions = if (canPostpone) postponeOptions else emptyList(),
            onQuickPostpone = if (canPostpone) { { date, clearTime -> actions.postponeOne(task, date, if (clearTime) "" else null) } } else null,
            highlight = uiState.highlight == task.id,
            onCustomPostpone = if (canPostpone) { { only -> uiState.picker = task to only } } else null,
        )
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        // 视图抽屉入口已关闭，右滑与点击标题都不再打开（2026-12-14 用户要求）。
        gesturesEnabled = false,
        modifier = with(editor) { modifier.handleOutsideTap() },
        drawerContent = {
            TaskViewDrawerContent(
                view = view,
                onSelectView = { view = it },
                onClose = { scope.launch { drawer.close() } },
            )
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.widthIn(max = 840.dp).fillMaxSize().align(Alignment.TopCenter)) {
                val header: CalendarHeader = { menu ->
                    TasksHeader(
                        onOpenSearch = onOpenSearch,
                        weekVisible = weekVisible,
                        onToggleWeek = weekContent?.let { { weekVisible = !weekVisible } },
                        onNew = onCreate?.let { create -> { if (editor.inlineTaskId != null) editor.pauseInline() else create() } },
                        calendarMenu = menu,
                    )
                }
                if (selection.active) {
                    val tab = tabs[pager.currentPage]
                    selection.Header(remember(derived, tab, toggledSections) { derived.selectableIds(tab, toggledSections) })
                } else if (weekVisible && weekContent != null) {
                    weekContent(header)
                    return@Column
                } else header {}
                if (!selection.active) StatusTabs(
                    doingTotal, overdue.size, doneRows.size, tabs[pager.currentPage], selection,
                    pageProgress = { pager.currentPage + pager.currentPageOffsetFraction },
                    onPick = { tab -> scope.launch { pager.animateScrollToPage(tabs.indexOf(tab), animationSpec = spring(Spring.DampingRatioNoBouncy, 520f)) } },
                )
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.weight(1f).fillMaxWidth().onSizeChanged { viewportHeight = it.height },
                    userScrollEnabled = !selection.active && editor.inlineTaskId == null,
                ) { page ->
                    val tab = tabs[page]
                    val list = androidx.compose.foundation.lazy.rememberLazyListState()
                    if (tab == "doing") RevealMovedTask(uiState, derived, list)
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize().then(
                            if (page == pager.currentPage) Modifier.testTag("todoList") else Modifier
                        ),
                        contentPadding = PaddingValues(bottom = 16.dp),
                    ) {
                        if (tab == "doing") {
                            mainSections.forEach { section ->
                                val rowsInSection = mainGroupsBySection[section].orEmpty()
                                if (rowsInSection.isEmpty()) {
                                    if (doingLayout.showEmptyDayPlaceholders && section in anchoredEmptySections) {
                                        item(key = "empty-$section") { EmptyDaySectionRow(section) }
                                    }
                                    return@forEach
                                }
                                val isCollapsed = isSectionCollapsed(section, defaultCollapsed = false, toggled = toggledSections)
                                item(key = "head-$section") {
                                    SectionHead(section, rowsInSection.size, isCollapsed) {
                                        toggledSections = if (section in toggledSections) toggledSections - section else toggledSections + section
                                    }
                                }
                                if (!isCollapsed) items(rowsInSection, key = { it.id }) { task ->
                                    ListRow(task)
                                }
                            }
                            laterGroups.forEach { (section, rowsInSection) ->
                                val isCollapsed = isSectionCollapsed(
                                    section = section,
                                    defaultCollapsed = doingLayout.collapsedByDefault(section),
                                    toggled = toggledSections,
                                )
                                item(key = "head-$section") {
                                    SectionHead(section, rowsInSection.size, isCollapsed) {
                                        toggledSections = if (section in toggledSections) toggledSections - section else toggledSections + section
                                    }
                                }
                                if (!isCollapsed) items(rowsInSection, key = { it.id }) { task ->
                                    ListRow(task)
                                }
                            }
                            if (doingLayout.showAllClearEmpty && !loading) {
                                item(key = "doing-empty") {
                                    EmptyBlock(
                                        title = "全部处理完了",
                                        subtitle = "逾期在「已逾期」，做完的在「已完成」",
                                        showCheckIcon = true,
                                        actionLabel = if (overdue.isNotEmpty()) "查看 ${overdue.size} 项已逾期" else null,
                                        onAction = if (overdue.isNotEmpty()) ({ selectTab("over") }) else null,
                                    )
                                }
                            }
                        }
                        if (tab == "over") {
                            if (!selection.active && overdue.size >= 2 && onPostpone != null) {
                                item(key = "over-action") {
                                    OverdueBatchBar(overdue.size) { actions.postponeAll() }
                                }
                            }
                            if (overdue.isEmpty() && !loading) {
                                item(key = "over-empty") { EmptyBlock("没有逾期的事了", "剩下的都在「进行中」里", showCheckIcon = true) }
                            } else {
                                items(overdue, key = { it.id }) { task ->
                                    ListRow(task, allowPostpone = true)
                                }
                            }
                        }
                        if (tab == "done") {
                            if (doneRows.isEmpty() && !loading) {
                                item(key = "done-empty") { EmptyBlock("还没有完成的事", "勾选待办后会出现在这里") }
                            } else {
                                items(doneRows, key = { it.id }) { task ->
                                    ListRow(task, completed = true)
                                }
                            }
                        }
                    }
                }
                selection.DeleteBar(deletion)
            }
            cn.jkp.qingji.ui.components.QingjiSnackbarHost(snackbar, Modifier.align(Alignment.TopCenter))
            PostponeFeedback(uiState, actions, deletion)
        }
    }
    previewId?.let { id ->
        tasks.firstOrNull { it.id == id }?.let { task ->
            TaskTitlePreview(task, onClose = { previewId = null }) {
                previewId = null
                if (onEditPage != null) onEditPage(task) else editor.beginInline(task, null)
            }
        }
    }
    tasks.firstOrNull { it.id == detailId }?.let { task ->
        TaskDetails(task, { detailId = null }, { update(it); detailId = null }, { updated -> update(updated) }, onEdit?.let { edit -> { detailId = null; edit(task) } }, {
            remove(task)
        })
    }
    PostponeDialogs(uiState, today, actions)
}
