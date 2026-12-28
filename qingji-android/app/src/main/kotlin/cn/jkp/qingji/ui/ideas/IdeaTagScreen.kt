package cn.jkp.qingji.ui.ideas

import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIconButton
import cn.jkp.qingji.ui.components.deletion.QingjiDeleteButton
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.deletion.Selection
import cn.jkp.qingji.ui.components.deletion.Entry
import cn.jkp.qingji.ui.components.deletion.Item
import cn.jkp.qingji.ui.components.deletion.Header
import cn.jkp.qingji.ui.components.deletion.DeleteBar
import cn.jkp.qingji.ui.components.deletion.rememberDeletion
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.idea.IdeaTagEntity
import cn.jkp.qingji.ui.components.QingjiChip
import cn.jkp.qingji.ui.components.QingjiSectionHead
import cn.jkp.qingji.ui.components.qingjiChipColors
import cn.jkp.qingji.ui.components.QingjiSurface
import cn.jkp.qingji.ui.components.QingjiTopBar
import kotlinx.coroutines.flow.catch
import cn.jkp.qingji.requireAppContainer
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.DialogTitleWeight

@Composable
fun IdeaTagScreen(
    modifier: Modifier = Modifier,
    suppliedRepository: IdeaRepository? = null,
    onClose: () -> Unit = {},
) {
    val context = LocalContext.current.applicationContext
    val container = requireAppContainer()
    val repo = suppliedRepository ?: container.ideas
    val selection = remember { Selection() }
    val deletion = rememberDeletion(repo.labelDeletions)
    val scope = rememberCoroutineScope()
    val state = remember(repo, scope) { IdeaState(repo, scope) }
    var readError by remember { mutableStateOf<String?>(null) }
    val tags by remember(repo) {
        repo.observeTags().catch { readError = "标签读取失败，请返回重试" }
    }.collectAsState(initial = emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    var renamingTag by remember { mutableStateOf<IdeaTagEntity?>(null) }
    var tagRename by remember { mutableStateOf("") }

    Column(modifier.fillMaxWidth()) {
        if (selection.active) {
            selection.Header(remember(tags) { tags.filterNot { it.isDeleted }.mapTo(linkedSetOf()) { it.id } })
        } else QingjiTopBar(
            title = "想法标签",
            actions = { selection.Entry(enabled = !state.busy && tags.any { !it.isDeleted }) },
            navigation = { QingjiBackButton(onClose) },
        )
        (readError ?: state.error)?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    "删除标签会保留历史想法；重新添加同名标签可恢复使用。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!selection.active) item {
                QingjiSurface(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = name, onValueChange = { name = it },
                            label = { Text("标签名称") },
                            modifier = Modifier.fillMaxWidth().dismissKeyboardOutside(),
                            singleLine = true,
                            enabled = !state.busy,
                            shape = RoundedCornerShape(12.dp),
                        )
                        Button(
                            onClick = { state.perform { repo.addTag(name); name = "" } },
                            enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(50),
                        ) { Text("添加标签") }
                    }
                }
            }
            item {
                QingjiSectionHead(
                    "当前标签", Modifier.padding(top = 10.dp),
                    trailing = "${tags.count { !it.isDeleted }} 个",
                )
            }
            items(tags.filter { !it.isDeleted }, key = { it.id }) { tag ->
                QingjiSurface(Modifier.fillMaxWidth().testTag("tagRow-${tag.id}")) {
                    selection.Item(tag.id, enabled = !state.busy, open = {}) {
                        Row(
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp).padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f)) {
                                QingjiChip(tag.name, qingjiChipColors(tag.name))
                            }
                            if (!selection.active) {
                                QingjiIconButton(ActionIcon.Edit, "修改标签：${tag.name}", enabled = !state.busy) {
                                    renamingTag = tag
                                    tagRename = tag.name
                                }
                                QingjiDeleteButton("删除标签：${tag.name}", enabled = !state.busy) {
                                    deletion.request(tag.id) {}
                                }
                            }
                        }
                    }
                }
            }
        }
        selection.DeleteBar(deletion)
    }
    renamingTag?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingTag = null },
            title = { Text("修改标签名称", fontWeight = DialogTitleWeight) },
            text = {
                OutlinedTextField(
                    modifier = Modifier.dismissKeyboardOutside(),
                    value = tagRename, onValueChange = { tagRename = it },
                    label = { Text("标签名称") },
                    singleLine = true,
                    enabled = !state.busy,
                )
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.keyboardTap(),
                    onClick = {
                        val next = tagRename
                        state.perform { repo.renameTag(target.id, next) }
                        renamingTag = null
                    },
                    enabled = !state.busy && tagRename.isNotBlank(),
                ) { Text("保存名称") }
            },
            dismissButton = { TextButton(onClick = { renamingTag = null }, enabled = !state.busy) { Text("取消", fontWeight = SecondaryActionWeight) } },
        )
    }
}
