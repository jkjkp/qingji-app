package cn.jkp.qingji.ui.components.deletion

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.domain.DeletePlan
import cn.jkp.qingji.domain.DeleteStore
import kotlinx.coroutines.*
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.DialogTitleWeight
import androidx.compose.ui.text.font.FontWeight

internal class DeleteController(
    private val store: DeleteStore,
    private val feedback: DeleteFeedback,
    private val scope: CoroutineScope,
) {
    val feedbackHeightPx get() = feedback.heightPx
    var pending by mutableStateOf(false)
        private set
    var writing by mutableStateOf(false)
        private set
    var plan by mutableStateOf<DeletePlan?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var onDone: () -> Unit = {}
    private var loading: Job? = null

    fun request(id: Long, after: () -> Unit) = request(setOf(id), after)

    fun request(ids: Set<Long>, after: () -> Unit) {
        if (pending || ids.isEmpty()) return
        pending = true
        onDone = after
        loading = scope.launch {
            try {
                plan = store.prepare(ids)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = (e as? IllegalArgumentException)?.message ?: "无法读取记录，请稍后重试"
            }
        }
    }

    fun dismiss() {
        if (writing) return
        loading?.cancel()
        plan = null
        pending = false
        error = null
        onDone = {}
    }

    fun confirm() {
        val selected = plan ?: return
        if (writing || error != null) return
        writing = true
        scope.launch {
            try {
                // 一旦确认，即便在写入期间旋转屏幕，已提交的操作也必须提供撤销凭据。
                withContext(NonCancellable) {
                    feedback.deleted(store, selected, selected.confirm())
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = (e as? IllegalArgumentException)?.message ?: "删除失败，未删除任何记录，请重试"
                return@launch
            } finally {
                writing = false
            }
            val complete = onDone
            dismiss()
            complete()
        }
    }
}

@Composable
internal fun rememberDeletion(store: DeleteStore, showSamples: Boolean = true): DeleteController {
    val scope = rememberCoroutineScope()
    val feedback = rememberFeedback(store)
    val controller = remember(store, feedback, scope) { DeleteController(store, feedback, scope) }
    if (controller.pending) DeleteConfirmDialog(controller, showSamples)
    return controller
}

@Composable
private fun DeleteConfirmDialog(controller: DeleteController, showSamples: Boolean) {
    val plan = controller.plan
    val error = controller.error
    val amount = plan?.let { "${it.count} ${it.kind.unit}" }
    val heading = when {
        error != null -> "未能删除"
        plan == null -> "正在核对记录"
        plan.count == 1 -> "删除这${plan.kind.unit}${plan.kind.label}？"
        else -> "删除选中的 $amount${plan.kind.label}？"
    }
    AlertDialog(
        onDismissRequest = controller::dismiss,
        shape = RoundedCornerShape(24.dp),
        title = { Text(heading, fontSize = 18.sp, fontWeight = DialogTitleWeight) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    error != null -> Text(error)
                    plan == null -> LinearProgressIndicator()
                    else -> {
                        if (showSamples) {
                            plan.samples.forEach { Text("「$it」", fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                            if (plan.count > 3) Text("以及其他 ${plan.count - 3} ${plan.kind.unit}")
                        }
                        Text(plan.impact, fontSize = 14.sp)
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = controller::dismiss,
                enabled = !controller.writing,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
            ) {
                Text(if (error == null) "取消" else "知道了", fontWeight = SecondaryActionWeight)
            }
        },
        confirmButton = {
            if (plan != null && error == null) TextButton(
                modifier = Modifier.testTag("confirmDeletion"),
                enabled = !controller.writing,
                onClick = controller::confirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(if (controller.writing) "删除中…" else if (plan.count == 1) "删除" else "删除 $amount")
            }
        },
    )
}
