package cn.jkp.qingji

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.ui.chat.StoredChatScreen
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.pack.AppHostState
import cn.jkp.qingji.ui.pack.QingjiDestination
import cn.jkp.qingji.ui.pack.QingjiUiPack
import cn.jkp.qingji.ui.search.SearchScreen
import cn.jkp.qingji.ui.tasks.StoredTasksScreen

/**
 * 统一路由回退宿主：先询问当前 UiPack 是否覆写目标页，未覆写时回退共享默认页面，
 * 并自动继承当前 UiPack 注入的设计系统 Token。
 */
@Composable
internal fun DestinationHost(
    pack: QingjiUiPack,
    host: AppHostState,
    destination: QingjiDestination,
    onBack: () -> Unit,
) {
    if (pack.renderOverride(destination, onBack)) return
    when (destination) {
        is QingjiDestination.Record -> {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                RecordDetailHost(destination.target, onClose = onBack, manual = destination.manual)
            }
        }
        is QingjiDestination.Search -> {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                SearchScreen(
                    Modifier.fillMaxSize(),
                    onClose = onBack,
                    initialKind = destination.initialKind,
                    locked = destination.locked,
                    detailHost = { target, onClose ->
                        DestinationHost(pack, host, QingjiDestination.Record(target, manual = true), onClose)
                    },
                )
            }
        }
        is QingjiDestination.MineSub -> {
            var searchOpen by rememberSaveable { mutableStateOf(false) }
            var searchKindName by rememberSaveable { mutableStateOf<String?>(null) }
            BackHandler(enabled = searchOpen) { searchOpen = false }
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                if (searchOpen) {
                    val kind = SearchKind.entries.firstOrNull { it.name == searchKindName }
                    DestinationHost(pack, host, QingjiDestination.Search(kind, locked = kind != null)) {
                        searchOpen = false
                    }
                } else {
                    MineHost(
                        theme = host.themeMode,
                        onThemeChange = host.onThemeModeChange,
                        modifier = Modifier.fillMaxSize(),
                        initialRoute = destination.route,
                        onExitRoot = onBack,
                        onOpenSearch = { kind ->
                            searchKindName = kind?.name
                            searchOpen = true
                        },
                        uiStyle = host.uiStyleId,
                        availableStyles = host.availablePacks,
                        onUiStyleChange = host.onUiStyleChange,
                        onOpenSettings = host.onOpenSettings,
                        onOpenAppearance = host.onOpenAppearance,
                    )
                }
            }
        }
        is QingjiDestination.Chat -> {
            BackHandler(onBack = onBack)
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize()) {
                    QingjiTopBar(
                        title = "AI 对话",
                        navigation = { QingjiBackButton(onBack) },
                    )
                    StoredChatScreen(
                        modifier = Modifier.weight(1f),
                        initial = destination.initialChatId,
                        detailHost = { target, onClose ->
                            DestinationHost(pack, host, QingjiDestination.Record(target, manual = false), onClose)
                        },
                    )
                }
            }
        }
        QingjiDestination.Tasks -> {
            BackHandler(onBack = onBack)
            var editingTaskId by rememberSaveable { mutableStateOf<Long?>(null) }
            var searchOpen by rememberSaveable { mutableStateOf(false) }
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                if (searchOpen) {
                    DestinationHost(
                        pack, host,
                        QingjiDestination.Search(SearchKind.TODO, locked = true),
                    ) { searchOpen = false }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        if (editingTaskId == null) {
                            QingjiTopBar(
                                title = "全部待办",
                                navigation = { QingjiBackButton(onBack) },
                            )
                        }
                        StoredTasksScreen(
                            modifier = Modifier.weight(1f),
                            editingTaskId = editingTaskId,
                            onEditingTaskChange = { editingTaskId = it },
                            onOpenSearch = { searchOpen = true },
                        )
                    }
                }
            }
        }
    }
}
