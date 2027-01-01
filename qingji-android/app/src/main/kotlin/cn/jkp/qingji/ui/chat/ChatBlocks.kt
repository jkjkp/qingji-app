package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIcon
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.domain.interaction.LocalWidget
import cn.jkp.qingji.domain.ledger.parseAmountFen
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.smallMetadata
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

/** 界面发出的统一行为请求；具体允许做什么由协调器按数据库记录判定。 */
@Immutable
internal class ChatActions(
    val send: (String) -> Unit,
    val confirm: (SessionInteraction, Set<Long>) -> Unit,
    val cancel: (SessionInteraction) -> Unit,
    val respond: (SessionInteraction, String) -> Unit,
    val edit: ((SessionInteraction, SessionProposal, Map<String, String>) -> Unit)?,
    val retry: (SessionInteraction) -> Unit,
    val open: (String, Long) -> Unit,
    val undo: ((String) -> Unit)? = null,
    val restore: (SessionInteraction) -> Unit = {},
    val skip: (SessionInteraction) -> Unit = {},
    val enterAmount: (Long) -> Unit = {},
    val review: (cn.jkp.qingji.domain.interaction.ReviewAction) -> Unit = {},
    val reference: ((DraftTarget) -> Unit)? = null,
    val composeMessage: (String) -> Unit = send,
    val retryOriginal: (Long, String) -> Unit = { _, text -> send(text) },
)

@Composable
internal fun ChatMessageItem(
    message: ChatEntry,
    busy: Boolean,
    blocked: Boolean,
    actions: ChatActions,
    leadingTurnGap: Boolean = false,
) {
    if (message.user) {
        // 新一轮用户提问前拉开更大间距，与同轮“问→答”形成清晰的视觉分组。
        Box(
            Modifier.fillMaxWidth().padding(top = if (leadingTurnGap) 14.dp else 0.dp),
            contentAlignment = Alignment.TopEnd,
        ) {
            Surface(
                modifier = Modifier.layout { measurable, constraints ->
                    // 气泡宽度仅影响测量，避免为每条用户消息单独子组合。
                    val width = (constraints.maxWidth * 0.85f).roundToInt().coerceAtLeast(constraints.minWidth)
                    val child = measurable.measure(constraints.copy(maxWidth = width))
                    layout(child.width, child.height) { child.placeRelative(0, 0) }
                },
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.065f),
                contentColor = MaterialTheme.colorScheme.onBackground,
            ) {
                SelectionContainer {
                    Text(message.content.orEmpty(), modifier = Modifier.testTag("chat-user-message").padding(horizontal = 16.dp, vertical = 11.dp))
                }
            }
        }
        return
    }
    // 一条回答可混排普通正文和结构化段落，选择范围止于这条消息。
    SelectionContainer {
        AssistantMessage(message, busy, blocked, actions)
    }
}

@Composable
private fun AssistantMessage(message: ChatEntry, busy: Boolean, blocked: Boolean, actions: ChatActions) {
    Column(Modifier.fillMaxWidth().testTag("chat-assistant-${message.id}"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message.blocks.forEachIndexed { index, block ->
            val previous = message.blocks.getOrNull(index - 1)
            when (block) {
                is ChatBlock.Text -> {
                    if (block.reminder!=null && block.link!=null) {
                        ReminderAnswer(block,block.reminder,block.link,actions)
                    } else {
                        Answer(block.text, block.legacyWidgets) { actions.send(it) }
                        DisableSelection {
                            block.link?.let { link ->
                                TextButton(onClick = { actions.open(link.kind,link.id) }) { Text(link.label); Spacer(Modifier.width(6.dp)); Text("›") }
                            }
                            block.retryInput?.let { input ->
                                TextButton(enabled=!busy && !blocked,onClick={
                                    block.retryTurnId?.let { actions.retryOriginal(it,input) } ?: actions.send(input)
                                }) { Text("重新识别") }
                            }
                        }
                    }
                }
                is ChatBlock.Structured -> {
                    StructuredMessageView(
                        block.blocks,
                        catalog = block.catalog,
                        onOpen = { kind, id -> actions.open(kind, id) },
                        // 追问只发新消息；授权仍只能来自真实交互卡。
                        onPrompt = { actions.send(it) },
                        valueText = { name -> block.catalog?.values?.get(name) },
                    )
                }
                is ChatBlock.Notice -> Text(block.text, style = MaterialTheme.typography.metadata,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                is ChatBlock.Result -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (block.status.isNotBlank()) Text(block.status,
                        style = MaterialTheme.typography.metadata,
                        color = MaterialTheme.colorScheme.primary)
                    if (block.text.isNotBlank()) Text(block.text,
                        style = MaterialTheme.typography.metadata,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                is ChatBlock.Proposal -> DisableSelection { ProposalBlock(block, busy, actions, previous.leadingText()) }
                is ChatBlock.Choice -> {
                    val question = block.widget.question.trim()
                    // 问卡的前言与选项之间可能还有数据展示。只查本条消息，保留前言的原始位置。
                    val shown = if (block.options == null) previous.leadingText().endsWith(question)
                        else message.blocks.subList(0, index).any { it.leadingText().endsWith(question) }
                    if (!shown) Text(block.widget.question)
                    DisableSelection { ChoiceBlock(block, busy, actions) }
                }
                is ChatBlock.Input -> {
                    if (!previous.leadingText().endsWith(block.widget.question.trim())) Text(block.widget.question)
                    DisableSelection { InputBlock(block, busy, actions) }
                }
                is ChatBlock.QuickReply -> DisableSelection { QuickReplyBlock(block, busy, blocked, actions) }
                is ChatBlock.Observation -> DisableSelection {
                    Observation(block.payload, actions.open, actions.review, enabled = !busy && !blocked, created = message.time)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceBlock(block: ChatBlock.Choice, busy: Boolean, actions: ChatActions) {
    val widget = block.widget
    if (block.interaction.decisionStatus != "pending") {
        ResolvedAnswer(block.interaction, widget.options)
        return
    }
    val options = block.options
    if (options != null) {
        // 最多四个普通选项。只为本地按钮避开同名文案，选项仍按各自 ID 和 action 派发。
        val skipLabel = listOf("跳过", "跳过本题", "跳过这个问题", "暂时跳过本题", "跳过本题，不作答")
            .first { label -> options.none { it.label.trim() == label } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            options.forEach { option ->
                OutlinedButton({
                    if (option.action == "enter_amount") actions.enterAmount(block.interaction.id)
                    else actions.respond(block.interaction, option.id)
                }, enabled = !busy) { Text(option.label) }
            }
            TextButton({ actions.skip(block.interaction) }, enabled = !busy) {
                Text(skipLabel, fontWeight = SecondaryActionWeight)
            }
        }
        return
    }
    // 旧卡只有标签，保留原来的金额键盘入口。新版只使用已校验的 action。
    val amount = widget.question.let { it.contains("多少钱") || it.contains("金额") || it.contains("多少元") } ||
        widget.options.any { it.label.contains("其他金额") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        widget.options.filterNot { it.label == "跳过" ||
            amount && (it.label.startsWith("其他") || it.label.startsWith("自定义") || it.label.startsWith("手动输入")) }
            .forEach { option ->
                OutlinedButton({ actions.respond(block.interaction, option.label) }, enabled = !busy) {
                    Text(option.label)
                }
            }
        if (amount) OutlinedButton({ actions.enterAmount(block.interaction.id) }, enabled = !busy) {
            Text("其他金额")
        }
        TextButton({ actions.skip(block.interaction) }, enabled = !busy) {
            Text("跳过", fontWeight = SecondaryActionWeight)
        }
    }
}

@Composable
private fun InputBlock(block: ChatBlock.Input, busy: Boolean, actions: ChatActions) {
    val colors = MaterialTheme.colorScheme
    val answered = block.interaction.decisionStatus != "pending"
    val values = remember(block.interaction.id) { mutableStateMapOf<String, String>() }
    var problem by remember(block.interaction.id) { mutableStateOf("") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm)) {
        if (answered) {
            val fields = block.widget.fields
            val options = fields.singleOrNull()?.options.orEmpty()
            Text(fields.joinToString("\n") { field ->
                if (fields.size == 1 || field.options.isEmpty()) field.label
                else field.label + " · " + field.options.joinToString(" / ") { it.label }
            }, style = MaterialTheme.typography.metadata)
            ResolvedAnswer(block.interaction, options)
            return@Column
        }
        block.widget.fields.forEach { field ->
            if (field.kind == "select" && field.options.isNotEmpty()) {
                FlowRow {
                    field.options.forEach { option ->
                        val active = values[field.key] == option.label
                        if (active) AssistChip(
                            onClick = {},
                            label = { Text(option.label) },
                            leadingIcon = { QingjiIcon(ActionIcon.Check, "已选中", size = 18.dp) },
                        )
                        else OutlinedButton({ values[field.key] = option.label }, enabled = !busy) { Text(option.label) }
                    }
                }
            } else {
                OutlinedTextField(values[field.key].orEmpty(), { values[field.key] = it },
                    modifier = Modifier.dismissKeyboardOutside(),
                    label = { Text(field.label) }, enabled = !busy, singleLine = field.kind != "multiline")
            }
        }
        if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.smallMetadata)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({
                problem = validate(block.widget.fields, values)
                if (problem.isEmpty()) actions.respond(block.interaction, describe(block.widget.fields, values))
            }, enabled = !busy) { Text("确定") }
            TextButton({ actions.skip(block.interaction) }, enabled = !busy) { Text("跳过") }
        }
    }
}

private fun validate(fields: List<LocalWidget.Field>, values: Map<String, String>): String {
    fields.forEach { field ->
        val value = values[field.key].orEmpty().trim()
        if (value.isEmpty()) return "请填写" + field.label
        if (field.kind == "amount") {
            val fen = runCatching { parseAmountFen(value) }.getOrNull() ?: return "金额格式不正确"
            if (fen <= 0) return "金额需大于 0"
        }
    }
    return ""
}

private fun describe(fields: List<LocalWidget.Field>, values: Map<String, String>): String =
    if (fields.size == 1) values[fields.first().key].orEmpty().trim()
    else fields.joinToString("，") { it.label + " " + values[it.key].orEmpty().trim() }

@Composable
private fun QuickReplyBlock(block: ChatBlock.QuickReply, busy: Boolean, blocked: Boolean, actions: ChatActions) {
    if (block.interaction.decisionStatus != "pending") {
        ResolvedAnswer(block.interaction, block.widget.items)
        return
    }
    FlowRow {
        block.widget.items.forEach { item ->
            AssistChip({ actions.respond(block.interaction, item.label) }, { Text(item.label) }, enabled = !busy && !blocked)
        }
    }
}
