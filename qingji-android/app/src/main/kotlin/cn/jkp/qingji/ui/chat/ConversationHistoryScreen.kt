package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.components.KeyboardTap
import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.QingjiIconButton
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.deletion.DeleteMenuItem
import cn.jkp.qingji.data.conversation.ConversationRow
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.chat.HistoryGroup
import cn.jkp.qingji.domain.chat.historyGroup
import cn.jkp.qingji.domain.chat.historyTimeLabel
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.smallMetadata
import cn.jkp.qingji.ui.theme.sectionTitle
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.DialogTitleWeight

/** 标题最多 36 字，与新建会话时自动生成的标题上限一致。 */
private const val TITLE_LIMIT = 36

/**
 * 对话历史页：按最后活跃时间分组，支持按标题搜索、切换、新建、重命名与删除。
 * 只读取会话与摘要，不触发模型调用；删除只清理对话，不改业务记录。
 */
@Composable
internal fun ConversationHistoryScreen(
    rows: List<ConversationRow>,
    current: String,
    busy: Boolean,
    onSelect: (String) -> Unit,
    onNew: () -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onClose: () -> Unit,
) {
    val now = remember { SystemTimeProvider.nowMillis() }
    var query by rememberSaveable { mutableStateOf("") }
    var renaming by remember { mutableStateOf<ConversationRow?>(null) }
    var deleting by remember { mutableStateOf<ConversationRow?>(null) }
    val keyword = query.trim()
    val grouped = remember(rows, keyword) {
        val buckets = rows.asSequence()
            .filter { keyword.isEmpty() || it.conversation.title.orEmpty().contains(keyword, ignoreCase = true) }
            .groupBy { historyGroup(it.conversation.lastActiveTime, now) }
        HistoryGroup.entries.mapNotNull { group -> buckets[group]?.let { group to it } }
    }

    Column(Modifier.fillMaxSize()) {
        QingjiTopBar(
            title = "对话历史",
            navigation = { QingjiBackButton(onClose) },
            actions = { QingjiIconButton(ActionIcon.NewChat, "新对话", enabled = !busy, onClick = onNew) },
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("history-search").dismissKeyboardOutside(),
            placeholder = { Text("搜索对话标题") },
            singleLine = true,
            shape = RoundedCornerShape(50),
        )
        when {
            rows.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("还没有对话", style = MaterialTheme.typography.titleMedium)
                    Text("点新建开始一次对话", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            grouped.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("没有找到相关对话", style = MaterialTheme.typography.titleMedium)
                    TextButton({ query = "" }, modifier = Modifier.heightIn(min = 48.dp).keyboardTap(KeyboardTap.KeepAndExecute)) { Text("清除搜索", fontWeight = SecondaryActionWeight) }
                }
            }
            else -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().imePadding(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
            ) {
                grouped.forEach { (group, items) ->
                    item(key = "header-${group.name}") {
                        Text(
                            group.label,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                                .testTag("history-group-${group.name}"),
                            style = MaterialTheme.typography.metadata,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(items, key = { it.conversation.id }) { row ->
                        HistoryRow(
                            row = row,
                            current = row.conversation.id == current,
                            busy = busy,
                            now = now,
                            onOpen = { onSelect(row.conversation.id) },
                            onRename = { renaming = row },
                            onDelete = { deleting = row },
                        )
                    }
                }
            }
        }
    }

    renaming?.let { row ->
        RenameDialog(
            initial = row.conversation.title.orEmpty(),
            onDismiss = { renaming = null },
            onSave = { title -> renaming = null; onRename(row.conversation.id, title) },
        )
    }
    deleting?.let { row ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除这条对话？", fontWeight = DialogTitleWeight) },
            text = { Text("只删除对话记录，记账、待办和想法不受影响。") },
            confirmButton = {
                TextButton(
                    onClick = { deleting = null; onDelete(row.conversation.id) },
                    enabled = !busy,
                    modifier = Modifier.semantics { contentDescription = "确认删除" },
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("取消", fontWeight = SecondaryActionWeight) } },
        )
    }
}

@Composable
private fun HistoryRow(
    row: ConversationRow,
    current: Boolean,
    busy: Boolean,
    now: Long,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val title = row.conversation.title.orEmpty().ifBlank { "未命名对话" }
    val preview = row.preview.orEmpty().replace('\n', ' ').trim().take(40).ifBlank { "从一句话开始" }
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(14.dp),
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("history-row-${row.conversation.id}"),
    ) {
        Row(
            Modifier.heightIn(min = 64.dp).padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width(3.dp).height(if (current) 32.dp else 0.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (current) MaterialTheme.colorScheme.primary else Color.Transparent),
            )
            Column(
                Modifier.weight(1f).padding(start = 10.dp, top = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    title,
                    style = if (current) MaterialTheme.typography.titleSmall else MaterialTheme.typography.sectionTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                historyTimeLabel(row.conversation.lastActiveTime, now),
                modifier = Modifier.padding(horizontal = 8.dp),
                style = MaterialTheme.typography.smallMetadata,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Box {
                QingjiIconButton(ActionIcon.More, "更多操作，$title", enabled = !busy) { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("重命名") },
                        leadingIcon = { QingjiIcon(ActionIcon.Edit) },
                        onClick = { menu = false; onRename() },
                    )
                    DeleteMenuItem { menu = false; onDelete() }
                }
            }
        }
    }
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    val clean = text.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名对话", fontWeight = DialogTitleWeight) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.length <= TITLE_LIMIT) text = it },
                modifier = Modifier.fillMaxWidth().testTag("history-rename-field").dismissKeyboardOutside(),
                label = { Text("名称") },
                singleLine = true,
                supportingText = { Text("${clean.length}/$TITLE_LIMIT") },
            )
        },
        confirmButton = {
            TextButton({ onSave(clean) }, modifier = Modifier.keyboardTap(), enabled = clean.isNotEmpty()) { Text("保存") }
        },
        dismissButton = { TextButton({ onDismiss() }) { Text("取消", fontWeight = SecondaryActionWeight) } },
    )
}
