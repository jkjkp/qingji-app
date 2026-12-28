package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.ui.components.deletion.rememberDeletion
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.requireAppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

/** 待办沿用既有编辑页：点开时按 ID 重新读取，不存在就提示并回搜索。 */
@Composable
internal fun TaskSearchDetail(
    id: Long,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    manual: Boolean = false,
) {
    val repository = requireAppContainer().tasks
    val deletion = if (manual) rememberDeletion(repository.deletions) else null
    val scope = rememberCoroutineScope()
    var task by remember { mutableStateOf<TaskEntity?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        task = repository.findActive(id)
        loaded = true
    }
    when {
        !loaded -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        task == null -> MissingRecord("待办不存在或已删除", onClose, modifier)
        else -> TaskEditor(
            task = task,
            saving = saving,
            onDismiss = onClose,
            fullPage = true,
            onSave = { input, onError ->
                if (!saving) {
                    saving = true
                    scope.launch {
                        try {
                            if (repository.save(id, input)) onClose() else onError("保存失败：待办已不存在")
                        } catch (e: IllegalArgumentException) {
                            onError(e.message ?: "输入无效")
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            onError("保存失败，请重试")
                        } finally {
                            saving = false
                        }
                    }
                }
            },
            onDelete = deletion?.let { { it.request(id, onClose) } },
            modifier = modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun MissingRecord(message: String, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        Text(message, style = MaterialTheme.typography.titleMedium)
        Text(
            "记录可能已被删除，返回后会重新搜索。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("返回搜索", fontWeight = SecondaryActionWeight) }
        Spacer(Modifier.weight(1f))
    }
}
