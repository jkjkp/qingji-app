package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiSnackbarHost
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.components.deletion.rememberDeletion
import androidx.activity.compose.BackHandler
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.domain.task.CalendarDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import cn.jkp.qingji.requireAppContainer
import cn.jkp.qingji.ui.tasks.week.WeekScreen

@Composable
fun StoredTasksScreen(modifier: Modifier = Modifier, editingTaskId: Long? = null, onEditingTaskChange: (Long?) -> Unit = {}, onInlineEditingChange: (Boolean) -> Unit = {}, focusTaskId: Long? = null, onFocusHandled: () -> Unit = {}, onOpenSearch: () -> Unit = {}, onSelecting: (Boolean) -> Unit = {}) {
    val context = LocalContext.current.applicationContext
    val container = requireAppContainer()
    val repository = container.tasks
    val deletion = rememberDeletion(repository.deletions)
    // 切标签回待办时先用上次快照渲染首帧；新数据仍由 Room Flow 回来覆盖。
    val cache = container.taskSnapshots
    val state = remember { TasksState(emptyList()) }
    val scope = rememberCoroutineScope()
    val errors = remember { SnackbarHostState() }
    var draft by remember { mutableStateOf<CalendarDraft?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var calendarEdit by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<TaskEntity?>(null) }
    var saving by remember { mutableStateOf(false) }
    var lastBatchPostponed by remember { mutableStateOf<List<TaskRepository.PostponeSnapshot>>(emptyList()) }
    fun save(id: Long?, input: TaskDetailsInput, onError: (String) -> Unit, close: () -> Unit) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                if (repository.save(id, input)) close() else onError("保存失败：待办已不存在")
            } catch (e: IllegalArgumentException) { onError(e.message ?: "输入无效") }
            catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                onError("保存失败，请重试")
            } finally { saving = false }
        }
    }
    var zone by remember { mutableStateOf(ZoneId.systemDefault()) }
    var nowMillis by remember { mutableLongStateOf(SystemTimeProvider.nowMillis()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                zone = ZoneId.systemDefault()
                nowMillis = SystemTimeProvider.nowMillis()
            }
        }
        val filter = IntentFilter().apply { addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED); addAction(Intent.ACTION_DATE_CHANGED) }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
    val presentation by produceState(cache.presentation, repository) {
        val rowCache = TaskRowCache()
        combine(repository.observeTasks(), repository.completions(), snapshotFlow { nowMillis to zone }) { tasks, marks, clock ->
            val instant = Instant.ofEpochMilli(clock.first).atZone(clock.second)
            presentTasks(tasks, marks, instant, rowCache)
        }.flowOn(Dispatchers.Default).conflate().collect {
            value = it
            cache.presentation = it.takeIf { frame -> frame.rows.size <= 2000 && frame.marksById.size <= 2000 }
        }
    }
    val frame = presentation
    LaunchedEffect(frame?.nextChange, nowMillis) {
        val next = frame?.nextChange ?: return@LaunchedEffect
        delay((next - SystemTimeProvider.nowMillis()).coerceAtLeast(1))
        nowMillis = SystemTimeProvider.nowMillis()
    }
    val tasks = frame?.tasks.orEmpty()
    val rows = frame?.rows.orEmpty()
    val marksById = frame?.marksById.orEmpty()
    val today = now.toLocalDate()
    val overview = rememberSaveableStateHolder()
    var showDetails by rememberSaveable { mutableStateOf(false) }
    fun openDetails(id: Long) {
        showDetails = true
        onEditingTaskChange(id)
    }
    if (editingTaskId != null) {
        fun closePage() {
            showDetails = false
            onEditingTaskChange(null)
        }
        val pageTask = tasks.firstOrNull { it.id == editingTaskId }
        if (pageTask != null) {
            TaskEditor(task = pageTask, showDetails = showDetails, saving = saving, onDismiss = { closePage() },
                onSave = { input, onError -> save(pageTask.id, input, onError) { closePage() } },
                onDelete = { deletion.request(pageTask.id) { closePage() } }, fullPage = true, modifier = modifier)
        } else {
            BackHandler { closePage() }
            Box(modifier) {
                QingjiTopBar(
                    title = if (frame == null) "正在加载待办" else "待办不存在",
                    navigation = { QingjiBackButton { closePage() } },
                )
            }
        }
        return
    }
    Box(modifier) {
        overview.SaveableStateProvider("overview") {
            TasksScreen(
                state = state, modifier = Modifier.fillMaxSize(), tasks = rows,
                loading = frame == null,
                daily = frame?.derived,
                weekContent = { header ->
                    WeekScreen(repository, tasks, marksById, today, zone, container.weekViewStore,
                        onDayTask = ::openDetails, header = header,
                    ) { id, proposed ->
                        calendarEdit = true
                        draft = proposed
                        selected = tasks.firstOrNull { it.id == id }
                        editorOpen = id == null || selected != null
                    }
                },
                onCreate = { calendarEdit = false; draft = null; selected = null; editorOpen = true },
                onEdit = { row ->
                    calendarEdit = false
                    draft = null
                    selected = tasks.firstOrNull { it.id == row.id }
                    editorOpen = selected != null
                },
                onEditPage = { row -> onEditingTaskChange(row.id) },
                onRename = { row, title -> repository.rename(row.id, title) },
                onInlineEditingChange = onInlineEditingChange,
                onUpdate = { row ->
                    scope.launch {
                        try {
                            if (row.repeat.isNotEmpty()) {
                                val rule = tasks.first { it.id == row.id }.repeatRule?.let(RepeatRule::decode)
                                if (rule?.quota != null) {
                                    if (!repository.quota(row.id,java.util.UUID.randomUUID().toString())) onEditingTaskChange(row.id)
                                    return@launch
                                }
                                val current = rows.first { it.id == row.id }
                                val slot = if (current.done) marksById[row.id]?.firstOrNull { it.slot in current.checkedSlots }?.slot else (row.checkedSlots - current.checkedSlots).firstOrNull()
                                    ?: (current.checkedSlots - row.checkedSlots).firstOrNull()
                                if (slot != null) repository.mark(row.id,slot,slot in row.checkedSlots)
                                else onEditingTaskChange(row.id)
                            } else if (!repository.setCompleted(row.id, row.done)) errors.showSnackbar("操作失败：待办已不存在")
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            errors.showSnackbar("操作失败，请重试")
                        }
                    }
                },
                controller = deletion,
                onSelecting = onSelecting,
                onPostpone = {
                    try {
                        val snapshots = repository.postponeOverdueToTodayWithUndo()
                        lastBatchPostponed = snapshots
                        snapshots.size
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        -1
                    }
                },
                onUndoPostponeAll = {
                    val snapshots = lastBatchPostponed
                    lastBatchPostponed = emptyList()
                    repository.restorePostponed(snapshots)
                },
                onPostponeOne = { row, targetDate, targetTime, deadlineOnly ->
                    val snapshot = repository.postponeTask(row.id, targetDate.toString(), targetTime, deadlineOnly, row.schedule)
                    snapshot?.let { saved -> { repository.restorePostponed(listOf(saved)) } }
                },
                focusTaskId = focusTaskId.takeIf { frame != null },
                onFocusHandled = onFocusHandled,
                onOpenSearch = onOpenSearch,
                today = now.toLocalDate(),
            )
        }
        QingjiSnackbarHost(errors, Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
    }
    if (editorOpen) {
        TaskEditor(
            task = selected, draft = draft,
            focusTitleOnOpen = !calendarEdit,
            saving = saving,
            onDismiss = { editorOpen = false },
            onSave = { input, onError ->
                save(selected?.id, input, onError) { editorOpen = false }
            },
            onDelete = selected?.let { task -> { deletion.request(task.id) { editorOpen = false } } },
        )
    }
}
