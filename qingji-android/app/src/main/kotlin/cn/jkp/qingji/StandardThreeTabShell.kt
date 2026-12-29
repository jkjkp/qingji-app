package cn.jkp.qingji

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import cn.jkp.qingji.domain.DeleteKind
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.ui.chat.StoredChatScreen
import cn.jkp.qingji.ui.components.QingjiNavigationBar
import cn.jkp.qingji.ui.components.QingjiNavigationItem
import cn.jkp.qingji.ui.components.deletion.DeleteNotices
import cn.jkp.qingji.ui.components.deletion.LocalFeedbackHosted
import cn.jkp.qingji.ui.designsystem.primitives.QingjiCanvas
import cn.jkp.qingji.ui.pack.AppHostState
import cn.jkp.qingji.ui.pack.QingjiDestination
import cn.jkp.qingji.ui.tasks.StoredTasksScreen
import cn.jkp.qingji.ui.tasks.TasksScreen
import cn.jkp.qingji.ui.tasks.TasksState

private data class StandardTabPage(val title: Int, val icon: Int)

private val standardPages = listOf(
    StandardTabPage(R.string.tab_tasks, R.drawable.ic_tasks),
    StandardTabPage(R.string.tab_mine, R.drawable.ic_person),
    StandardTabPage(R.string.tab_chat, R.drawable.ic_chat),
)

/**
 * 共享标准三标签外壳（待办 / 我的 / 对话）：
 * 由经典极简、Dawn 极简与暗夜珊瑚共用，画布与底栏外观由当前设计系统驱动。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StandardThreeTabShell(
    host: AppHostState,
    renderDestination: @Composable (QingjiDestination, onBack: () -> Unit) -> Unit,
) {
    var selected by rememberSaveable {
        mutableIntStateOf(if (host.initialReminderHealth) 1 else if (host.initialChatId == null) 0 else 2)
    }
    LaunchedEffect(host.aiEnabled) { if (!host.aiEnabled && selected == 2) selected = 0 }
    var editingTaskId by rememberSaveable { mutableStateOf<Long?>(null) }
    var focusTaskId by rememberSaveable { mutableStateOf<Long?>(host.initialTaskId) }
    var inlineEditing by rememberSaveable { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var mineAtRoot by rememberSaveable { mutableStateOf(true) }
    var chatAtRoot by rememberSaveable { mutableStateOf(true) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchKind by rememberSaveable { mutableStateOf<String?>(null) }
    fun openSearch(kind: SearchKind?) {
        searchKind = kind?.name
        searchOpen = true
    }
    BackHandler(enabled = searchOpen) { searchOpen = false }
    val pageState = rememberSaveableStateHolder()
    val shellModifier = if (host.topOverlayActive) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()
    QingjiCanvas(modifier = shellModifier) {
        val tabAtRoot = when (selected) {
            1 -> mineAtRoot
            2 -> chatAtRoot
            else -> true
        }
        val showNavigation = !selecting && tabAtRoot && editingTaskId == null && !inlineEditing && !searchOpen && !host.topOverlayActive
        val dockChat = selected == 2 && host.aiEnabled && showNavigation
        var taskBarHeight by rememberSaveable { mutableIntStateOf(0) }
        var navigationBarHeight by remember { mutableIntStateOf(0) }
        val ime = WindowInsets.ime
        // 键盘只让对话内容避让，底栏固定在原位被键盘覆盖；内容同时扣除自身已避让的底栏高度。
        val chatImeClearance = remember(ime, navigationBarHeight) {
            ime.exclude(WindowInsets(bottom = navigationBarHeight))
        }
        val rootInsets = when {
            dockChat -> WindowInsets.systemBars.union(WindowInsets.displayCutout)
            selected == 0 && inlineEditing -> WindowInsets.safeDrawing.union(WindowInsets.ime)
            else -> WindowInsets.safeDrawing
        }
        Column(Modifier.fillMaxSize().windowInsetsPadding(rootInsets)) {
            CompositionLocalProvider(LocalFeedbackHosted provides true) {
                Box(
                    Modifier.weight(1f).fillMaxWidth()
                        .then(if (dockChat) Modifier.windowInsetsPadding(chatImeClearance) else Modifier),
                ) {
                    val tabModifier = if (searchOpen) Modifier.fillMaxSize().clearAndSetSemantics {}
                        .padding(bottom = with(LocalDensity.current) { (if (selected == 0) taskBarHeight else 0).toDp() })
                        else Modifier.fillMaxSize()
                    if (selected == 0 || selected == 2 && !host.aiEnabled) {
                        pageState.SaveableStateProvider("tasks") {
                            if (LocalInspectionMode.current) {
                                val tasksState = remember { TasksState() }
                                TasksScreen(tasksState, tabModifier, onOpenSearch = { openSearch(SearchKind.TODO) })
                            } else StoredTasksScreen(
                                tabModifier, editingTaskId, { editingTaskId = it }, { inlineEditing = it },
                                onSelecting = { selecting = it },
                                focusTaskId = focusTaskId, onFocusHandled = { focusTaskId = null },
                                onOpenSearch = { openSearch(SearchKind.TODO) },
                            )
                        }
                    } else if (selected == 1) {
                        pageState.SaveableStateProvider("mine") {
                            MineHost(
                                theme = host.themeMode,
                                onThemeChange = host.onThemeModeChange,
                                modifier = tabModifier,
                                initialHealth = host.initialReminderHealth,
                                searchOpen = searchOpen,
                                onAtRootChange = { mineAtRoot = it },
                                onOpenSearch = ::openSearch,
                                uiStyle = host.uiStyleId,
                                availableStyles = host.availablePacks,
                                onUiStyleChange = host.onUiStyleChange,
                                onOpenSettings = host.onOpenSettings,
                                onOpenAppearance = host.onOpenAppearance,
                            )
                        }
                    } else {
                        pageState.SaveableStateProvider("chat") {
                            StoredChatScreen(
                                Modifier.fillMaxSize(), host.initialChatId,
                                onAtRootChange = { chatAtRoot = it },
                                detailHost = { target, onClose ->
                                    renderDestination(QingjiDestination.Record(target, manual = false), onClose)
                                },
                            )
                        }
                    }
                    if (searchOpen) {
                        val kind = SearchKind.entries.firstOrNull { it.name == searchKind }
                        renderDestination(QingjiDestination.Search(kind, locked = kind != null)) {
                            searchOpen = false
                        }
                    }
                    if (!host.topOverlayActive) {
                        DeleteNotices(onlyKinds = if (selected == 2 && !searchOpen) setOf(DeleteKind.Idea, DeleteKind.Ledger) else null)
                    }
                }
            }
            if (showNavigation) StandardAdaptiveNavigationBar(
                modifier = Modifier.onSizeChanged {
                    navigationBarHeight = it.height
                    if (selected == 0) taskBarHeight = it.height
                },
                dockChat = dockChat,
                ai = host.aiEnabled,
                selected = selected,
                onSelect = { selected = it },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StandardAdaptiveNavigationBar(
    modifier: Modifier,
    dockChat: Boolean,
    ai: Boolean,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    // 键盘展开时底栏保留原位被键盘逐帧覆盖，仅清除语义避免读屏摸到被遮挡的标签。
    val coveredByIme = dockChat && WindowInsets.isImeVisible
    QingjiNavigationBar(
        items = standardPages.take(if (ai) 3 else 2).mapIndexed { index, page ->
            QingjiNavigationItem(
                label = stringResource(page.title),
                icon = { Icon(painterResource(page.icon), contentDescription = null) },
                onClick = { onSelect(index) },
                selected = index == selected,
            )
        },
        modifier = modifier.then(
            if (coveredByIme) Modifier.clearAndSetSemantics {} else Modifier.testTag("bottomNavigation"),
        ),
    )
}
