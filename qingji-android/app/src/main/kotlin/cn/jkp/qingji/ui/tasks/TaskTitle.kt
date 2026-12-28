package cn.jkp.qingji.ui.tasks

import android.text.InputType
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.theme.metadata
import kotlinx.coroutines.flow.collectLatest

/** 按标题实际排版定位光标，长按菜单仍以整行为坐标原点。 */
internal class TaskTitleHit {
    var rowOrigin = Offset.Zero
    var actionOrigin = Offset.Zero
    var titleOrigin = Offset.Zero
    var layout: TextLayoutResult? = null
    var pendingCursor: Int? = null
}

@Composable
internal fun TaskTitle(
    task: TaskSample, editing: TextFieldState?, hit: TaskTitleHit,
    modifier: Modifier, actions: Modifier,
    showPostpone: Boolean, viewportHeight: Int, bringIntoView: BringIntoViewRequester?,
    onOutsideTap: () -> Unit, onDone: () -> Unit, onFullText: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge
    val padding = if (showPostpone) 10.dp else 12.dp
    val showTime = showPostpone && task.time.isNotEmpty()
    var truncated by remember(task.title) { mutableStateOf(false) }
    Column(modifier) {
        Column(
            Modifier.fillMaxWidth().then(if (editing == null) actions else Modifier).heightIn(min = 48.dp)
                .padding(top = padding, bottom = if (editing == null && truncated) 0.dp else padding),
            verticalArrangement = Arrangement.Center,
        ) {
            if (editing != null && bringIntoView != null) {
                val metadataHeight = MaterialTheme.typography.metadata.lineHeight
                val maxLines = with(LocalDensity.current) {
                    val extra = if (showTime) metadataHeight.toPx() + 2.dp.toPx() else 0f
                    val available = viewportHeight - padding.toPx() * 2 - extra - 1.dp.toPx()
                    if (viewportHeight == 0) 4 else (available / style.lineHeight.toPx()).toInt().coerceIn(1, 4)
                }
                InlineTitleField(editing, maxLines, bringIntoView, onOutsideTap, onDone)
            } else {
                Text(
                    task.title, Modifier.fillMaxWidth().onGloballyPositioned { hit.titleOrigin = it.positionInWindow() }
                        .semantics { if (task.repeat.isNotEmpty()) contentDescription = "${task.title}，${task.repeat}" },
                    style = style, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    textDecoration = if (task.done) TextDecoration.LineThrough else null,
                    color = if (task.done) colors.onSurfaceVariant else colors.onSurface,
                    onTextLayout = {
                        hit.layout = it
                        truncated = it.hasVisualOverflow || it.isLineEllipsized(it.lineCount - 1)
                    },
                )
            }
            if (showTime) Text(task.time, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.metadata, color = colors.error)
        }
        if (editing == null && truncated) {
            Box(
                Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable(role = Role.Button, onClickLabel = "查看待办全文", onClick = onFullText),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text("全文", style = MaterialTheme.typography.labelLarge, color = colors.tertiary)
            }
        }
    }
}

// 标题在屏幕上自然折行，输入法仍按单段标题提供「完成」键。只调整此输入框的键盘提示。
private val titleIme = PlatformTextInputInterceptor { request, next ->
    next.startInputMethod { attributes ->
        request.createInputConnection(attributes).also {
            attributes.inputType = attributes.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE.inv()
        }
    }
}

@Composable
private fun InlineTitleField(
    state: TextFieldState, maxLines: Int, bringIntoView: BringIntoViewRequester,
    onOutsideTap: () -> Unit, onDone: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    var height by remember { mutableIntStateOf(0) }
    LaunchedEffect(focus) {
        withFrameNanos { }
        focus.requestFocus()
        bringIntoView.bringIntoView()
    }
    // 输入增加行数以及键盘改变视口时都要保证整行可见，动画中只处理最后一帧。
    LaunchedEffect(bringIntoView, density) {
        snapshotFlow { ime.getBottom(density) to height }.collectLatest { (_, h) ->
            if (h > 0) { withFrameNanos { }; withFrameNanos { }; bringIntoView.bringIntoView() }
        }
    }
    InterceptPlatformTextInput(titleIme) {
        BasicTextField(
            state = state,
            modifier = Modifier.fillMaxWidth().onSizeChanged { height = it.height }
                .focusRequester(focus).dismissKeyboardOutside(onOutsideTap = onOutsideTap)
                .onPreviewKeyEvent {
                    if ((it.key == Key.Enter || it.key == Key.NumPadEnter) && state.composition == null) {
                        if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) onDone()
                        true
                    } else false
                }.semantics { contentDescription = "编辑待办标题" },
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = maxLines),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            onKeyboardAction = { onDone() },
        )
    }
}
