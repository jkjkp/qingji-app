package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.displaySummary
import cn.jkp.qingji.ui.components.QingjiIcon
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.task.TaskTimeSections
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.components.deletion.DeleteMenuItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskRow(task: TaskSample, onToggle: () -> Unit, onDelete: () -> Unit,
    onEditPage: () -> Unit,
    active: Boolean, onActiveChange: (Boolean) -> Unit, onBounds: (Rect) -> Unit,
    viewportHeight: Int, onFullText: () -> Unit,
    editingText: TextFieldState?, onOutsideTap: () -> Unit, onDone: () -> Unit,
    postponeOptions: List<PostponeOption> = emptyList(),
    onQuickPostpone: ((LocalDate, Boolean) -> Unit)? = null,
    highlight: Boolean = false,
    onCustomPostpone: ((Boolean) -> Unit)? = null) {
    val titleHit = remember(task.id) { TaskTitleHit() }
    // 标题可见时，行底的勾选圈仍可能被键盘遮住，滚动目标必须覆盖整行。
    val bringIntoView = if (editingText != null) remember { BringIntoViewRequester() } else null
    var postponeMenuOpen by remember(task.id) { mutableStateOf(false) }
    var pressPoint by remember(task.id) { mutableStateOf<IntOffset?>(null) }
    var menuAnchor by remember(task.id) { mutableStateOf<IntOffset?>(null) }
    val colors = MaterialTheme.colorScheme
    val titleInteraction = remember(task.id) { MutableInteractionSource() }
    val pressed by titleInteraction.collectIsPressedAsState()
    // 整行统一绘制按压反馈，松手后保持到操作菜单关闭。
    val rowColor = when {
        highlight -> colors.primaryContainer
        active || pressed -> colors.onSurface.copy(alpha = 0.08f).compositeOver(colors.background)
        editingText != null -> colors.surfaceVariant
        else -> colors.background
    }
    val reminderSummary = remember(task) {
        if (task.done || task.reminderPlan == null && !task.startReminder && !task.dueReminder) null
        else task.reminders().takeIf { it.items.isNotEmpty() }?.displaySummary(task.schedule?.startDate == null)
    }
    val titleActions = Modifier
        .onGloballyPositioned { titleHit.actionOrigin = it.positionInWindow() }
        .pointerInput(titleHit) {
            awaitEachGesture {
                val down = awaitFirstDown(pass = PointerEventPass.Initial)
                val point = titleHit.actionOrigin + down.position
                pressPoint = (point - titleHit.rowOrigin).round()
                try {
                    waitForUpOrCancellation(PointerEventPass.Initial)
                } finally {
                    pressPoint = null
                }
            }
        }
        .combinedClickable(
            interactionSource = titleInteraction,
            indication = null,
            onClickLabel = "编辑待办",
            onClick = {
                onActiveChange(false)
                onEditPage()
            },
            onLongClickLabel = "显示编辑和删除",
            onLongClick = {
                menuAnchor = pressPoint
                onActiveChange(true)
            },
        )
        .semantics {
            if (reminderSummary != null) stateDescription = "提醒，$reminderSummary"
        }
    val late = task.section == "已逾期" && !task.done
    val showPostpone = late && onQuickPostpone != null && onCustomPostpone != null
    val dimTextColor = dimText()
    Box(Modifier.fillMaxWidth()
        .then(if (bringIntoView != null) Modifier.bringIntoViewRequester(bringIntoView) else Modifier)
        .onGloballyPositioned { titleHit.rowOrigin = it.positionInWindow(); onBounds(it.boundsInWindow()) }
        .semantics { customActions = listOf(CustomAccessibilityAction("删除：${task.title}") { onDelete(); true }) }) {
        if (active) {
            // 以触点为零尺寸锚点，菜单自行向可用侧展开。读屏或键盘触发时用行中心。
            val point = menuAnchor
            Box(if (point == null) Modifier.align(Alignment.Center) else Modifier.absoluteOffset { point }) {
                TaskActionMenu(
                    title = task.title,
                    onDismiss = { onActiveChange(false) },
                    onEdit = onEditPage,
                    onDelete = onDelete,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth()
                .background(rowColor)
                .heightIn(min = if (showPostpone && task.time.isNotEmpty()) 60.dp else 56.dp)
                .padding(start = 16.dp, end = if (showPostpone) 8.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val progress = task.slots.isNotEmpty() && !task.done
            Surface(onClick = onToggle, enabled = editingText == null, shape = CircleShape,
                color = rowColor,
                modifier = Modifier.size(48.dp).semantics {
                    contentDescription = if (progress) "逐个勾选：${task.title}" else if (task.done) "取消完成：${task.title}" else "完成：${task.title}"
                    if (!progress) { role = Role.Checkbox; toggleableState = if (task.done) androidx.compose.ui.state.ToggleableState.On else androidx.compose.ui.state.ToggleableState.Off }
                },
            ) {
                Canvas(Modifier.padding(13.dp)) {
                    val doneCircle = if (task.done) dimTextColor else colors.outline
                    drawCircle(doneCircle, style = if (task.done) androidx.compose.ui.graphics.drawscope.Fill else Stroke(1.5.dp.toPx()))
                    if (task.done) {
                        drawLine(androidx.compose.ui.graphics.Color.White, Offset(size.width * .25f, size.height * .5f), Offset(size.width * .43f, size.height * .68f), 1.8.dp.toPx())
                        drawLine(androidx.compose.ui.graphics.Color.White, Offset(size.width * .43f, size.height * .68f), Offset(size.width * .76f, size.height * .32f), 1.8.dp.toPx())
                    }
                }
            }
            TaskTitle(
                task, editingText, titleHit, Modifier.weight(1f), titleActions, showPostpone, viewportHeight,
                bringIntoView, onOutsideTap, onDone, onFullText,
            )
            if (showPostpone) {
                Box {
                    Box(
                        Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)
                            .clickable(enabled = editingText == null, onClickLabel = "推迟待办") { onActiveChange(false); postponeMenuOpen = true }
                            .semantics { contentDescription = "推迟：${task.title}" }
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "推迟",
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(colors.onBackground.copy(alpha = 0.06f))
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurface,
                        )
                    }
                    DropdownMenu(
                        expanded = postponeMenuOpen,
                        onDismissRequest = { postponeMenuOpen = false },
                        containerColor = colors.surface,
                    ) {
                        val todayOption = postponeOptions.firstOrNull()
                        val movedToday = todayOption?.let { task.schedule?.movedTo(it.date) }
                        val nowTime = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(ZoneId.systemDefault()).toLocalTime()
                        val todaySlotExpired = todayOption != null && movedToday != null &&
                            (movedToday.dueTime != null || movedToday.startTime != null) &&
                            TaskTimeSections.isOverdue(
                                movedToday.startDate, movedToday.startTime,
                                movedToday.dueDate, movedToday.dueTime,
                                todayOption.date.atTime(nowTime),
                            )
                        postponeOptions.forEachIndexed { index, option ->
                            val isTodayWithExpiredSlot = index == 0 && todaySlotExpired
                            val keptTime = movedToday?.dueTime ?: movedToday?.startTime
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                trailingIcon = {
                                    val hint = if (isTodayWithExpiredSlot && keptTime != null) "${option.dateHint} $keptTime"
                                    else option.dateHint + " 周" + "一二三四五六日"[option.date.dayOfWeek.value - 1]
                                    Text(hint, style = MaterialTheme.typography.metadata, color = colors.onSurfaceVariant)
                                },
                                onClick = {
                                    postponeMenuOpen = false
                                    onQuickPostpone(option.date, false)
                                },
                            )
                            if (isTodayWithExpiredSlot) {
                                DropdownMenuItem(
                                    text = { Text("今天（全天）") },
                                    trailingIcon = {
                                        Text(option.dateHint + " 全天", style = MaterialTheme.typography.metadata, color = colors.onSurfaceVariant)
                                    },
                                    onClick = {
                                        postponeMenuOpen = false
                                        onQuickPostpone(option.date, true)
                                    },
                                )
                            }
                        }
                        HorizontalDivider(color = colors.outlineVariant)
                        DropdownMenuItem(
                            text = { Text("自选日期…") },
                            onClick = {
                                postponeMenuOpen = false
                                onCustomPostpone(false)
                            },
                        )
                        if (task.schedule?.isRange == true) DropdownMenuItem(
                            text = { Text("仅修改截止时间") },
                            onClick = {
                                postponeMenuOpen = false
                                onCustomPostpone(true)
                            },
                        )
                    }
                }
            } else if (task.time.isNotEmpty()) {
                Text(task.time,
                    style = MaterialTheme.typography.metadata,
                    color = when {
                        late -> colors.error
                        task.repeat.isNotEmpty() -> accentGreen()
                        else -> colors.onSurfaceVariant
                    })
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
}

@Composable
private fun TaskActionMenu(title: String, onDismiss: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    DropdownMenu(
        expanded = true,
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
    ) {
        DropdownMenuItem(
            text = { Text("编辑", fontWeight = SecondaryActionWeight) },
            leadingIcon = { QingjiIcon(ActionIcon.Edit) },
            modifier = Modifier.semantics { contentDescription = "编辑：$title" },
            onClick = { onDismiss(); onEdit() },
        )
        DeleteMenuItem(Modifier.semantics { contentDescription = "删除：$title" }) {
            onDismiss()
            onDelete()
        }
    }
}
