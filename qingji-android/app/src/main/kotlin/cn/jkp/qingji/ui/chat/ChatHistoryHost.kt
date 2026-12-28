package cn.jkp.qingji.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import cn.jkp.qingji.data.conversation.TurnRepository
import kotlinx.coroutines.launch

@Composable
internal fun ChatHistoryHost(
    state: ChatStateHolder,
    repo: TurnRepository,
    snapshots: ChatSnapshotCache,
    busy: Boolean,
) {
    val cid = state.selected
    val scope = rememberCoroutineScope()
    BackHandler { state.history = false }
    val sessions by remember(repo) { repo.sessionRows() }.collectAsState(emptyList())
    ConversationHistoryScreen(
        rows = sessions,
        current = cid,
        busy = busy,
        onSelect = { state.selected = it; state.history = false },
        onNew = { state.selected = ""; state.draft = ""; state.error = ""; state.history = false },
        onRename = { id, title -> scope.launch {
            runCatching { repo.renameSession(id, title) }
                .onFailure { state.error = it.message ?: "重命名失败，请重试" }
        } },
        onDelete = { id ->
            // 删除当前会话时先记下剩余的最近一条，避免闪回空会话。
            val next = sessions.firstOrNull { it.conversation.id != id }?.conversation?.id ?: ""
            scope.launch {
                runCatching { repo.deleteSession(id) }
                    .onSuccess { snapshots.remove(id); state.removePosition(id); if (id == cid) state.selected = next }
                    .onFailure { state.error = it.message ?: "删除失败，请稍后再试" }
            }
        },
        onClose = { state.history = false },
    )
}
