package cn.jkp.qingji.ui.tasks

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.text.TextRange

// 只随列表页面保存，不把未提交的标题写进任务或活动记录。
internal data class InlineDraft(
    val original: String, val text: String, val start: Int, val end: Int,
) : java.io.Serializable

internal class TaskInlineEditor(
    id: MutableState<Long?>,
    val inlineText: TextFieldState,
    private val drafts: MutableMap<Long, InlineDraft>,
    private val clearFocus: () -> Unit,
) {
    var inlineTaskId by id
        private set
    var inlineSaving by mutableStateOf(false)
        private set
    private var screenPosition by mutableStateOf(Offset.Zero)
    val taskBounds = mutableStateMapOf<Long, Rect>()
    var openTaskId by mutableStateOf<Long?>(null)

    fun pauseInline() {
        val id = inlineTaskId ?: return
        if (inlineSaving) return
        val original = drafts.getValue(id).original
        val text = inlineText.text.toString()
        val selection = inlineText.selection
        if (text == original) drafts.remove(id)
        else drafts[id] = InlineDraft(original, text, selection.start, selection.end)
        inlineTaskId = null
        clearFocus()
    }

    fun closeInline() {
        inlineTaskId?.let { drafts.remove(it) }
        inlineTaskId = null
        clearFocus()
    }

    suspend fun finishInline(
        tasks: List<TaskSample>,
        snackbar: SnackbarHostState,
        onRename: suspend (TaskSample, String) -> Boolean,
    ) {
        val id = inlineTaskId ?: return
        if (inlineSaving) return
        val title = inlineText.text.toString().trim()
        if (title.isEmpty()) { snackbar.showSnackbar("标题不能为空"); return }
        val task = tasks.firstOrNull { it.id == id }
        if (task == null) { snackbar.showSnackbar("保存失败：待办已不存在"); return }
        inlineSaving = true
        try {
            if (title != task.title && !onRename(task, title)) {
                snackbar.showSnackbar("保存失败：待办已不存在")
            } else closeInline()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            snackbar.showSnackbar("保存失败，请重试")
        } finally { inlineSaving = false }
    }

    fun beginInline(task: TaskSample, offset: Int?) {
        // 无障碍点击也遵守首次收起、再次点击才编辑的顺序。
        if (inlineTaskId != null) {
            if (inlineTaskId != task.id) pauseInline()
            return
        }
        // 若已从详情页或对话改名，旧草稿不能覆盖新标题。
        val cursor = offset?.coerceIn(0, task.title.length) ?: task.title.length
        val draft = drafts[task.id]?.takeIf { it.original == task.title }
            ?: InlineDraft(task.title, task.title, cursor, cursor)
        drafts[task.id] = draft
        inlineText.edit {
            replace(0, length, draft.text)
            selection = TextRange(draft.start, draft.end)
        }
        inlineTaskId = task.id
    }

    @Composable
    fun Modifier.handleOutsideTap(): Modifier {
        val keyboardVisible by rememberUpdatedState(WindowInsets.isImeVisible)
        return this.onGloballyPositioned { screenPosition = it.positionInWindow() }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val point = down.position + screenPosition
                    val open = openTaskId
                    if (open != null && taskBounds[open]?.contains(point) != true) openTaskId = null
                    val editing = inlineTaskId
                    // 键盘展开时窗口已拦截外部轻触，传到这里的滚动不能丢弃草稿。
                    if (!keyboardVisible && editing != null && taskBounds[editing]?.contains(point) != true) {
                        down.consume()
                        pauseInline()
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    }
                }
            }
    }
}

@Composable
internal fun rememberTaskInlineEditor(): TaskInlineEditor {
    val id = rememberSaveable { mutableStateOf<Long?>(null) }
    val draft = rememberTextFieldState()
    val drafts = rememberSaveable { hashMapOf<Long, InlineDraft>() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val clearFocus by rememberUpdatedState<() -> Unit> {
        focusManager.clearFocus()
        keyboard?.hide()
    }
    return remember(id, draft, drafts) { TaskInlineEditor(id, draft, drafts) { clearFocus() } }
}
