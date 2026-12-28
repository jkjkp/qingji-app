package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.agent.structured.DisplayBlock
import cn.jkp.qingji.agent.structured.DisplayMessage
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.agent.structured.RenderOutcome
import cn.jkp.qingji.ui.theme.metadata

/**
 * 生成中与终稿共用一套展示状态。C 模式整包返回，等待阶段只显示进度，
 * 校验通过后一次性替换；停止或失败都不清掉已经通过校验的内容。
 */
internal sealed interface StructuredAnswerState {
    data object Waiting : StructuredAnswerState
    data class Ready(val message: DisplayMessage) : StructuredAnswerState
    data class Stopped(val message: DisplayMessage? = null) : StructuredAnswerState
    data class Failed(val message: String, val retryable: Boolean = true) : StructuredAnswerState
}

/** 解码结果映射为界面状态；失败只使用固定中文提示，不回显协议。 */
internal fun RenderOutcome.toAnswerState(): StructuredAnswerState = when (this) {
    is RenderOutcome.Ready -> StructuredAnswerState.Ready(message)
    is RenderOutcome.Unavailable -> StructuredAnswerState.Failed(message)
    is RenderOutcome.Rejected -> StructuredAnswerState.Failed(userMessage())
}

@Composable
internal fun StructuredAnswerPanel(
    state: StructuredAnswerState,
    modifier: Modifier = Modifier,
    catalog: RenderCatalog? = null,
    onOpen: ((String, Long) -> Unit)? = null,
    onPrompt: ((String) -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    valueText: (String) -> String? = { null },
) {
    Column(
        modifier.fillMaxWidth().testTag("structured-answer"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (state) {
            StructuredAnswerState.Waiting -> {
                Text("正在整理回答…", modifier = Modifier.testTag("structured-waiting"))
                Text("展示内容一次返回，通常需要几秒",
                    style = MaterialTheme.typography.metadata,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is StructuredAnswerState.Ready -> Blocks(state.message, catalog, onOpen, onPrompt, valueText)
            is StructuredAnswerState.Stopped -> {
                state.message?.let { Blocks(it, catalog, onOpen, onPrompt, valueText) }
                Text(
                    if (state.message == null) "已停止，未生成内容" else "已停止生成",
                    style = MaterialTheme.typography.metadata,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("structured-stopped"),
                )
            }
            is StructuredAnswerState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("structured-failed"))
                if (state.retryable && onRetry != null) {
                    // 只重建展示，不重放已经执行过的业务写入。
                    TextButton(onRetry) { Text("重新生成回答") }
                }
            }
        }
    }
}

@Composable
private fun Blocks(
    message: DisplayMessage,
    catalog: RenderCatalog?,
    onOpen: ((String, Long) -> Unit)?,
    onPrompt: ((String) -> Unit)?,
    valueText: (String) -> String?,
) {
    val blocks = message.modelBlocks()
    if (blocks.isNotEmpty()) {
        StructuredMessageView(blocks, catalog = catalog, onOpen = onOpen, onPrompt = onPrompt, valueText = valueText)
    }
}

/** 供测试与后续接入使用：只取模型块，本地交互仍由消息映射渲染。 */
internal fun DisplayMessage.modelBlocks(): List<ModelBlock> =
    blocks.mapNotNull { (it as? DisplayBlock.Model)?.block }
