package cn.jkp.qingji.ui.ideas

import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.components.KeyboardTap
import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.QingjiIconButton
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.idea.IdeaTagEntity
import cn.jkp.qingji.ui.components.qingjiChipColors
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

internal data class IdeaTagLabel(val id: Long?, val name: String, val deleted: Boolean = false) {
    val label get() = if (deleted) "$name（已删除）" else name
}

internal fun selectedIdeaTags(tags: List<IdeaTagEntity>, ids: List<Long>, pending: List<String>): List<IdeaTagLabel> {
    val chosen = ids.toSet()
    return tags.filter { it.id in chosen }.map { IdeaTagLabel(it.id, it.name, it.isDeleted) } +
        pending.map { IdeaTagLabel(null, it) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IdeaTagSheet(
    tags: List<IdeaTagEntity>,
    initialIds: List<Long>,
    initialPending: List<String>,
    onDismiss: () -> Unit,
    onDone: (List<Long>, List<String>) -> Unit,
) {
    // 面板内的变动只在点完成时交给编辑器，数据库写入留给整条想法的保存事务。
    var ids by rememberSaveable { mutableStateOf(initialIds) }
    var pending by rememberSaveable { mutableStateOf(initialPending) }
    var query by rememberSaveable { mutableStateOf("") }
    val selected = remember(tags, ids, pending) { selectedIdeaTags(tags, ids, pending) }
    val name = query.trim()
    val matches = remember(tags, name) {
        tags.filter { !it.isDeleted && it.name.contains(name, ignoreCase = true) }
            .sortedByDescending { it.name == name }
    }
    val known = matches.firstOrNull()?.name == name
    val chosen = selected.any { it.name == name }
    val restore = name.isNotEmpty() && !known && tags.any { it.isDeleted && it.name == name }
    // 用打开时的标签数量确定高度，避免输入每个字或连续点选时面板反复跳动。
    val sheetHeight = remember(tags) {
        val rows = tags.count { !it.isDeleted } + initialPending.size
        (300 + rows.coerceAtMost(5) * 52).dp
    }
    val list = rememberLazyListState()
    LaunchedEffect(name) { list.scrollToItem(0) }
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = colors.surface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = sheetHeight).padding(horizontal = QingjiSpacing.PageHorizontal)) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text("取消", fontWeight = SecondaryActionWeight, color = colors.onSurfaceVariant) }
                Text("编辑标签", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { onDone(ids, pending) }, modifier = Modifier.keyboardTap()) { Text("完成", color = colors.tertiary) }
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "搜索或新建标签" }.dismissKeyboardOutside(),
                singleLine = true,
                placeholder = { Text("搜索或新建标签", maxLines = 1) },
                leadingIcon = { QingjiIcon(ActionIcon.Search, size = 20.dp) },
                trailingIcon = if (query.isEmpty()) null else {
                    { QingjiIconButton(ActionIcon.Close, "清空搜索") { query = "" } }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                shape = RoundedCornerShape(14.dp),
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f), state = list,
                contentPadding = PaddingValues(top = 12.dp, bottom = 16.dp),
            ) {
                if (name.isNotEmpty() && !chosen && !known) {
                    item {
                        Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).keyboardTap(KeyboardTap.KeepAndExecute).clickable(role = Role.Button) {
                            pending = pending + name
                            query = ""
                        }.padding(vertical = 8.dp), verticalArrangement = Arrangement.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (!restore) QingjiIcon(ActionIcon.Add, size = 20.dp)
                                Text(if (restore) "恢复并选用「$name」" else "新建并选用「$name」",
                                    style = MaterialTheme.typography.titleMedium)
                            }
                            Text(if (restore) "保存想法后，标签库中会恢复此标签。" else "点选后添加，随想法一起保存。",
                                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (name.isEmpty() || chosen && !known) {
                    item {
                        Text("已选 ${selected.size}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            selected.forEach { tag ->
                                SelectedTag(tag) {
                                    if (tag.id == null) pending = pending - tag.name else ids = ids - tag.id
                                }
                            }
                        }
                    }
                }
                if (matches.isNotEmpty()) {
                    item {
                        Text(if (name.isEmpty()) "全部标签" else "搜索结果",
                            Modifier.padding(vertical = 8.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                    }
                    items(matches, key = { it.id }) { tag ->
                        val checked = tag.id in ids
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp).keyboardTap(KeyboardTap.KeepAndExecute).toggleable(
                                value = checked, role = Role.Checkbox, onValueChange = {
                                    ids = if (it) ids + tag.id else ids - tag.id
                                    if (name.isNotEmpty()) query = ""
                                },
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Text(tag.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Spacer(Modifier.size(16.dp).background(qingjiChipColors(tag.name).container, CircleShape))
                        }
                    }
                } else if (name.isEmpty() && selected.isEmpty()) {
                    item {
                        Text("输入名称即可创建第一个标签", Modifier.padding(vertical = 16.dp),
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedTag(tag: IdeaTagLabel, onRemove: () -> Unit) {
    val colors = qingjiChipColors(tag.name)
    Box(
        modifier = Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp)
            .keyboardTap(KeyboardTap.KeepAndExecute).clickable(role = Role.Button, onClick = onRemove)
            .semantics { contentDescription = "从这条想法移除${tag.name}" },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(colors.container, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tag.label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, color = colors.content)
            QingjiIcon(ActionIcon.Close, size = 16.dp, tint = colors.content)
        }
    }
}
