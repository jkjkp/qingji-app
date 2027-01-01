package cn.jkp.qingji.ui.ideas

import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.components.ChevronDirection
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.R
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.idea.IdeaTagEntity
import cn.jkp.qingji.domain.idea.localDateTime
import cn.jkp.qingji.domain.idea.occurredMillis
import cn.jkp.qingji.ui.components.*
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.DialogTitleWeight
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun IdeaEditor(
    isNew: Boolean,
    originalContent: String,
    originalTitle: String,
    originalTime: Long,
    originalTagIds: List<Long>,
    tags: List<IdeaTagEntity>,
    busy: Boolean,
    onClose: () -> Unit,
    onSave: (IdeaInput) -> Unit,
    modifier: Modifier = Modifier,
    saveCount: Int = 0,
) {
    val zone = remember { ZoneId.systemDefault() }
    val initial = remember(originalTime) { localDateTime(originalTime, zone) }
    val initialDate = initial.toLocalDate().toString()
    val initialTime = initial.toLocalTime().withSecond(0).withNano(0).toString()
    var date by rememberSaveable { mutableStateOf(initialDate) }
    var time by rememberSaveable { mutableStateOf(initialTime) }
    val title = rememberTextFieldState(originalTitle)
    val body = rememberTextFieldState(originalContent, TextRange.Zero)
    // 仅成功保存后将待建标签替换为实际 ID，保留正文选区和滚动位置。
    var ids by rememberSaveable(saveCount) { mutableStateOf(originalTagIds) }
    var pending by rememberSaveable(saveCount) { mutableStateOf(emptyList<String>()) }
    var showTags by rememberSaveable { mutableStateOf(false) }
    var showDate by rememberSaveable { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    var autoFocus by rememberSaveable { mutableStateOf(isNew) }
    LaunchedEffect(Unit) {
        if (autoFocus) {
            autoFocus = false
            requester.requestFocus()
        }
    }
    val dateChanged = date != initialDate || time != initialTime
    val titleChanged = title.text.toString().trim() != originalTitle
    val tagsChanged = remember(ids, pending, originalTagIds) { pending.isNotEmpty() || ids.toSet() != originalTagIds.toSet() }
    val dirty = dateChanged || titleChanged || tagsChanged || body.text.toString() != originalContent
    BackHandler {
        if (!busy) {
            focus.clearFocus()
            if (dirty) discard = true else onClose()
        }
    }
    val selected = remember(tags, ids, pending) { selectedIdeaTags(tags, ids, pending) }
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal)) {
        val summary = remember(date, time) {
            LocalDate.parse(date).format(DateTimeFormatter.ofPattern("yyyy年M月d日")) + "  " + time
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !busy, role = Role.Button) {
                focus.clearFocus()
                showDate = true
            }.semantics { contentDescription = "发生时间，$summary" },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_calendar), null, Modifier.size(18.dp), colors.onSurfaceVariant)
            Text(summary, Modifier.weight(1f, fill = false), color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium)
            QingjiChevron(Modifier.size(18.dp), ChevronDirection.Down)
        }
        val style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 26.sp, color = colors.onSurface)
        // 标题比正文大一档并加细分隔线，空标题时占位也明确属于标题区；新建仍聚焦正文。
        val titleStyle = style.copy(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
        BasicTextField(
            state = title,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .semantics { contentDescription = "想法标题" },
            textStyle = titleStyle,
            cursorBrush = SolidColor(colors.primary),
            enabled = !busy,
            lineLimits = TextFieldLineLimits.SingleLine,
            decorator = { field ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    if (title.text.isEmpty()) Text("标题（可选）", style = titleStyle, color = colors.onSurfaceVariant)
                    field()
                }
            },
        )
        HorizontalDivider(color = colors.outlineVariant, modifier = Modifier.testTag("ideaTitleDivider"))
        // 正文占满剩余高度，短文末行下的留白在输入期间可用于收键盘。
        val minEditHeight = with(LocalDensity.current) { 48.dp.toPx() }
        var textHeight by remember { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
        BasicTextField(
            onTextLayout = { result ->
                result()?.let { textHeight = it.getLineBottom(it.lineCount - 1) }
            },
            state = body,
            modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp, bottom = 12.dp)
                .dismissKeyboardOutside { maxOf(minEditHeight, textHeight) }
                .focusRequester(requester).semantics { contentDescription = "想法内容" },
            textStyle = style,
            cursorBrush = SolidColor(colors.primary),
            enabled = !busy,
            decorator = { field ->
                Box {
                    if (body.text.isEmpty()) Text("记下此刻的想法…", style = style, color = colors.onSurfaceVariant)
                    field()
                }
            },
        )
        HorizontalDivider(color = colors.outlineVariant)
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TagSummary(selected, enabled = !busy, modifier = Modifier.weight(1f)) {
                focus.clearFocus()
                showTags = true
            }
            Button(
                enabled = !busy && dirty && body.text.isNotBlank(),
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = {
                    focus.clearFocus()
                    // 只改正文或标签时保留原始秒、毫秒，避免误记一次时间变更。
                    val at = if (dateChanged) occurredMillis(date, time, zone) else originalTime
                    onSave(IdeaInput(body.text.toString(), at, ids.toSet(), pending, title.text.toString()))
                },
            ) {
                when {
                    busy -> Text("保存中…")
                    saveCount > 0 && !dirty -> {
                        QingjiIcon(ActionIcon.Check, size = 16.dp)
                        Spacer(Modifier.width(4.dp))
                        Text("已保存")
                    }
                    else -> Text("保存")
                }
            }
        }
    }
    if (showTags) IdeaTagSheet(tags, ids, pending, onDismiss = { showTags = false }) { chosen, created ->
        ids = chosen
        pending = created
        showTags = false
    }
    if (showDate) TaskDateTimeDialog(
        label = "发生", date = date, time = time, allowClear = false, requireTime = true,
        onDismiss = { showDate = false },
        onConfirm = { day, clock -> date = day; time = clock; showDate = false },
    )
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text("放弃这次修改？", fontWeight = DialogTitleWeight) },
        text = { Text("标题、正文、时间和标签的修改都不会保存。") },
        confirmButton = { TextButton(onClick = onClose) { Text("放弃修改", color = colors.error) } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("继续编辑", fontWeight = SecondaryActionWeight) } },
    )
}

@Composable
private fun TagSummary(
    selected: List<IdeaTagLabel>,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = "编辑标签" }, contentAlignment = Alignment.CenterStart) {
        val limit = when {
            maxWidth < 136.dp * scale -> 0
            maxWidth < 210.dp * scale -> 1
            else -> 2
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.ic_idea_tag), null, Modifier.size(20.dp), color)
            if (selected.isEmpty() || limit == 0) {
                Text(if (selected.isEmpty()) "添加标签" else "标签 ${selected.size}", color = color,
                    style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                selected.take(limit).forEach {
                    QingjiChip(it.label, qingjiChipColors(it.name), Modifier.weight(1f, fill = false))
                }
                if (selected.size > limit) Text("+${selected.size - limit}", color = color, style = MaterialTheme.typography.metadata)
                QingjiIcon(ActionIcon.Add, size = 18.dp, tint = color)
            }
        }
    }
}
