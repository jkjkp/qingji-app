package cn.jkp.qingji.ui.components.deletion

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import cn.jkp.qingji.domain.DeleteKind
import cn.jkp.qingji.domain.DeletePlan
import cn.jkp.qingji.domain.DeleteStore
import cn.jkp.qingji.domain.UndoDeletion
import cn.jkp.qingji.rememberAppContainer
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import kotlinx.coroutines.*

// 凭据只留在当前进程的容器。不能写入 Bundle，大批量选择可能超过 Binder 限额。
internal class DeleteFeedback {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var heightPx by mutableIntStateOf(0)
        private set
    private val entries = mutableStateListOf<Notice>()
    private class Notice(val source: DeleteStore, val kind: DeleteKind, val text: String, val undo: UndoDeletion?) {
        val deadline = SystemClock.elapsedRealtime() + 5_000
    }

    fun deleted(source: DeleteStore, plan: DeletePlan, undo: UndoDeletion) {
        val amount = if (plan.count == 1) "" else " ${plan.count} ${plan.kind.unit}"
        notify(Notice(source, plan.kind, "已删除$amount${plan.kind.label}", undo))
    }

    private fun notify(notice: Notice) {
        entries.add(notice)
        scope.launch {
            delay(5_000)
            entries.remove(notice)
        }
    }

    private fun restore(notice: Notice) {
        if (!entries.remove(notice) || SystemClock.elapsedRealtime() >= notice.deadline) return
        scope.launch {
            try {
                notice.undo?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(Notice(notice.source, notice.kind, (e as? IllegalArgumentException)?.message ?: "撤销失败，未恢复任何记录", null))
            }
        }
    }

    fun hasFeedback(store: DeleteStore) = entries.any { it.source === store }

    @Composable
    fun Notices(modifier: Modifier = Modifier, source: DeleteStore? = null, onlyKinds: Set<DeleteKind>? = null) {
        val current = entries.filter {
            (source == null || it.source === source) && (onlyKinds == null || it.kind in onlyKinds) &&
                it.deadline > SystemClock.elapsedRealtime()
        }
        if (current.isEmpty()) return
        DisposableEffect(this) { onDispose { heightPx = 0 } }
        val colors = QingjiDesign.colors
        val shapes = QingjiDesign.shapes
        val surface = QingjiDesign.surface
        val isDark = QingjiDesign.isDark
        Column(modifier.fillMaxWidth().onSizeChanged { heightPx = it.height }
            .padding(12.dp).heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
            current.forEach { notice ->
                key(notice) {
                    val isError = notice.undo == null
                    val borderColor = if (isError) colors.feedbackError.copy(alpha = 0.55f) else colors.feedbackBorder
                    Surface(
                        shape = RoundedCornerShape(shapes.feedbackRadius),
                        color = colors.feedbackBg,
                        contentColor = colors.feedbackContent,
                        border = BorderStroke(surface.cardBorderWidth, borderColor),
                        shadowElevation = if (isDark) 2.dp else 6.dp,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .padding(start = 16.dp, end = if (notice.undo == null) 16.dp else 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isError) {
                                Box(Modifier.size(7.dp).background(colors.feedbackError, CircleShape))
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(notice.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            if (notice.undo != null) TextButton(
                                onClick = { restore(notice) },
                                colors = ButtonDefaults.textButtonColors(contentColor = colors.feedbackAction),
                            ) { Text("撤销") }
                        }
                    }
                }
            }
        }
    }
}

internal val LocalFeedbackHosted = staticCompositionLocalOf { false }

@Composable
internal fun BoxScope.DeleteNotices(onlyKinds: Set<DeleteKind>? = null) {
    rememberAppContainer()?.deleteFeedback?.Notices(Modifier.align(Alignment.BottomCenter), onlyKinds = onlyKinds)
}

@Composable
internal fun rememberFeedback(store: DeleteStore): DeleteFeedback {
    val feedback = rememberAppContainer()?.deleteFeedback ?: remember { DeleteFeedback() }
    if (!LocalFeedbackHosted.current && feedback.hasFeedback(store)) {
        // 独立宿主（如单页面测试）没有应用级操作提示区。
        Popup(alignment = Alignment.BottomCenter) { feedback.Notices(source = store) }
    }
    return feedback
}
