package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.OptionItem
import cn.jkp.qingji.ui.components.InlineNotice
import cn.jkp.qingji.ui.components.OptionSheet
import cn.jkp.qingji.ui.components.QingjiChevron
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.data.task.TaskType
import cn.jkp.qingji.data.task.presetTypes
import cn.jkp.qingji.ui.components.QingjiTextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.DialogTitleWeight

@Composable
internal fun TaskStyleEditor(
    repository: TaskRepository, typeId: Long?,
    select: (Long?) -> Unit,
) {
    val types by remember(repository) { repository.types() }.collectAsState(presetTypes)
    val selected = types.find { it.id == typeId }
    var sheet by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<TaskType?>(null) }
    val focus = LocalFocusManager.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable {
            focus.clearFocus()
            sheet = true
        }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("类型", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.width(16.dp))
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected != null) TypeDot(selected.rgb)
            Text(
                selected?.name ?: "无类型",
                color = if (selected == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            QingjiChevron(Modifier.padding(start = 8.dp).size(20.dp))
        }
    }
    if (sheet) {
        OptionSheet(
            title = "类型",
            showLeading = true,
            onDismiss = { sheet = false },
            groups = listOf(
                listOf(OptionItem("无类型", selected == null, onClick = { select(null); sheet = false })) +
                    types.map { type ->
                        OptionItem(
                            label = type.name,
                            selected = type.id == typeId,
                            color = type.rgb,
                            actionIcon = ActionIcon.Edit.takeIf { type.id > 0 },
                            actionLabel = "修改类型：${type.name}",
                            onAction = if (type.id > 0) ({ sheet = false; editing = type }) else null,
                            onClick = { select(type.id); sheet = false },
                        )
                    },
                listOf(OptionItem(
                    label = "自定义类型",
                    selected = false,
                    icon = ActionIcon.Add,
                    onClick = { sheet = false; editing = TaskType(name = "", rgb = 0x268970) },
                )),
            ),
        )
    }
    editing?.let { type ->
        EditTypeDialog(type, repository, { editing = null }) { select(it); editing = null }
    }
}

@Composable
private fun TypeDot(rgb: Int) {
    Spacer(Modifier.padding(end = 6.dp).size(14.dp).background(Color(rgb or 0xFF000000.toInt()), CircleShape))
}

@Composable
private fun EditTypeDialog(type: TaskType, repository: TaskRepository, dismiss: () -> Unit, saved: (Long) -> Unit) {
    var name by rememberSaveable { mutableStateOf(type.name) }
    var hex by rememberSaveable { mutableStateOf("%06X".format(type.rgb)) }
    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val rgb = hex.takeIf { it.matches(Regex("[0-9a-fA-F]{6}")) }?.toInt(16)
    AlertDialog(onDismissRequest = { if (!saving) dismiss() }, containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(if (type.id == 0L) "新建类型" else "修改类型", fontWeight = DialogTitleWeight) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                QingjiTextField(name, { name = it }, "类型名称")
                FlowRow(Modifier.keyboardTap()) {
                    listOf("268970", "5875D8", "DE8741", "CA5F71", "9863CB").forEach { color ->
                        IconButton({ hex = color }, Modifier.semantics { contentDescription = "选择颜色 #$color" }) {
                            TypeDot(color.toInt(16))
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (rgb != null) TypeDot(rgb)
                    QingjiTextField(hex, { hex = it.removePrefix("#") }, "颜色（六位 RGB）", isError = rgb == null)
                }
                if (type.id != 0L) InlineNotice("使用此类型的待办会同步更新")
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        }, confirmButton = {
            TextButton({
                saving = true
                scope.launch {
                    try {
                        saved(repository.saveType(type.id.takeIf { it > 0 }, name, requireNotNull(rgb)))
                    } catch (e: CancellationException) { throw e }
                    catch (e: IllegalArgumentException) { error = e.message.orEmpty() }
                    catch (_: Exception) { error = "保存类型失败，请重试" }
                    finally { saving = false }
                }
            }, modifier = Modifier.keyboardTap(), enabled = rgb != null && name.isNotBlank() && !saving) { Text("保存类型") }
        }, dismissButton = { TextButton(dismiss, enabled = !saving) { Text("取消", fontWeight = SecondaryActionWeight) } })
}
