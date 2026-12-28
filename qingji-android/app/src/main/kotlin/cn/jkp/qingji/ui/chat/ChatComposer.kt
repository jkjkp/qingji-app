package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.components.KeyboardTap
import android.os.SystemClock
import android.view.ViewConfiguration
import androidx.activity.compose.BackHandler
import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIcon
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import cn.jkp.qingji.ui.components.QingjiIconButton
import cn.jkp.qingji.agent.TurnCoordinator
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatComposer(
    readDraft: () -> String,
    onDraftChange: (String) -> Unit,
    busy: Boolean,
    canSend: Boolean,
    hasPendingInteraction: Boolean,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    answering: Boolean = false,
    amount: Boolean = false,
    onTextMode: () -> Unit = {},
    canInterrupt: Boolean = false,
    reference: DraftTarget? = null,
    drafts: List<ChatDraft> = emptyList(),
    clearReference: () -> Unit = {},
    amountFocusRequest: Long = 0L,
) {
    val draft = readDraft()
    val valid = remember(reference, drafts) { reference == null || reference.resolve(drafts) != null }
    // 发送和停止共用同一位置，避免双击发送立即取消刚开始的回合。
    var sentAt by remember { mutableLongStateOf(0L) }
    var previous by remember { mutableStateOf<String?>(null) }
    fun justSent() = SystemClock.uptimeMillis() - sentAt <= ViewConfiguration.getDoubleTapTimeout()
    fun send() {
        if (draft.isBlank() || justSent() && previous==draft) return
        sentAt = SystemClock.uptimeMillis()
        previous = draft
        onSend(draft)
    }
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // 输入法未消费返回键时，先收起键盘。保留输入文字，避免直接退出对话。
    BackHandler(enabled = focused && WindowInsets.isImeVisible) {
        keyboard?.hide()
        focusManager.clearFocus()
    }
    // 收起键盘后仍处于金额模式，再点击同一个选项也应重新聚焦，不消费已编辑的文字与引用。
    LaunchedEffect(amount, reference, amountFocusRequest) {
        if (amount || reference != null && valid) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    val surface = QingjiDesign.surface
    val borderColor = if (focused) QingjiDesign.colors.focusRing else surface.cardBorderColor
    val borderWidth = if (focused && QingjiDesign.motion.snappySpring) 2.dp else surface.cardBorderWidth
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = surface.cardAlpha.coerceAtLeast(0.88f)),
        border = BorderStroke(borderWidth, borderColor),
        shadowElevation = 2.dp,
    ) {
        Column {
            if (reference != null) ReferenceBar(
                remember(reference, drafts) { reference.label(drafts) }, valid, clearReference,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    modifier = Modifier.weight(1f).focusRequester(focus).onFocusChanged { focused = it.isFocused }
                        .dismissKeyboardOutside(protectOutside = draft.isNotEmpty()),
                    keyboardOptions = KeyboardOptions(keyboardType = if (amount) KeyboardType.Decimal else KeyboardType.Text),
                    placeholder = {
                        Text(
                            if (amount) "输入金额（元）"
                            else if (reference != null) "想怎么改…"
                            else if (answering && hasPendingInteraction) "回答或说点别的…"
                            else "说一句话…",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    maxLines = 5,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                    ),
                )
                if (amount) TextButton(onClick = onTextMode, modifier = Modifier.keyboardTap(KeyboardTap.KeepAndExecute)) { Text("文字", fontWeight = SecondaryActionWeight) }
                if (valid && canInterrupt && draft.isNotBlank()) {
                    TextButton({ send() }, modifier = Modifier.keyboardTap()) { Text("停止并发送") }
                }
                FilledIconButton(
                    onClick = {
                        if (!busy) send()
                        else if (!justSent()) onStop()
                    },
                    enabled = busy || (valid && draft.isNotBlank() && canSend),
                    modifier = Modifier.padding(bottom = 4.dp).size(48.dp).keyboardTap(),
                ) {
                    if (busy) QingjiIcon(ActionIcon.Stop, "停止")
                    else QingjiIcon(ActionIcon.Send, "发送")
                }
            }
        }
    }
}

@Composable
private fun ReferenceBar(label: String, valid: Boolean, remove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val value = if (valid) label else "内容已变化，请重新选择或移除引用"
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        Text(value, Modifier.weight(1f).padding(start = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = if (valid) colors.primary else colors.error, style = MaterialTheme.typography.labelLarge)
        QingjiIconButton(ActionIcon.Close, "移除引用",
            modifier = Modifier.keyboardTap(KeyboardTap.KeepAndExecute), onClick = remove)
    }
}

@Composable
internal fun StreamingTurnFooter(active: Boolean, coordinator: TurnCoordinator) {
    val partial by coordinator.partial.collectAsState()
    Text(if (active) partial.ifBlank { "处理中…" } else "处理中…")
}
