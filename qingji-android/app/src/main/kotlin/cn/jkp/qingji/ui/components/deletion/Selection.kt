package cn.jkp.qingji.ui.components.deletion

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.QingjiBarAction
import cn.jkp.qingji.ui.components.QingjiBarTitle
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.barAction

@Stable
internal class Selection {
    var active by mutableStateOf(false)
        private set
    var ids by mutableStateOf(emptySet<Long>())
        private set
    fun begin(id: Long? = null) {
        ids = if (id == null) emptySet() else setOf(id)
        active = true
    }
    fun close() {
        active = false
        ids = emptySet()
    }
    fun toggle(id: Long) {
        ids = if (id in ids) ids - id else ids + id
    }
    fun select(next: Set<Long>) { ids = next }
}

@Composable
internal fun Selection.Entry(
    enabled: Boolean,
    textStyle: TextStyle = MaterialTheme.typography.barAction,
    label: String = "多选",
) {
    QingjiBarAction(label, enabled = enabled, textStyle = textStyle) { begin() }
}

@Composable
internal fun Selection.Header(
    available: Set<Long>,
    onSelectAll: (Set<Long>) -> Unit = ::select,
) {
    if (!active) return
    BackHandler { close() }
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.clearFocus(force = true) }
    // 折叠分节或数据刷新只缩小选区，绝不自动勾选新增记录。
    LaunchedEffect(available) { select(ids.intersect(available)) }
    val all = ids.isNotEmpty() && ids == available
    val title = "已选择 ${ids.size} 项"
    val selectLabel = "全选"
    val actionStyle = MaterialTheme.typography.labelLarge
    val cancelStyle = actionStyle.copy(fontWeight = FontWeight.Medium)
    val countStyle = actionStyle.copy(fontWeight = FontWeight.SemiBold)
    // 左上角选范围（全选 ↔ 全不选），右上角退出；两者同字重，仅主色与中性色区分主次。
    val cancel: @Composable () -> Unit = {
        QingjiBarAction(
            "取消",
            textStyle = cancelStyle,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            onClick = ::close,
        )
    }
    val toggleAll: @Composable () -> Unit = {
        QingjiBarAction(
            if (all) "全不选" else selectLabel,
            enabled = available.isNotEmpty(),
            textStyle = actionStyle,
            contentColor = MaterialTheme.colorScheme.primary,
        ) {
            if (all) select(emptySet()) else onSelectAll(available)
        }
    }
    // 预留最长操作和全选后的计数，点选时不让按钮在两行之间跳动。
    val measurer = rememberTextMeasurer()
    val required = with(LocalDensity.current) {
        val gap = QingjiSpacing.GapSm.roundToPx()
        fun actionWidth(label: String, style: TextStyle = actionStyle) = maxOf(
            ButtonDefaults.MinWidth.roundToPx(),
            measurer.measure(label, style).size.width + 2 * gap,
        )
        measurer.measure("已选择 ${available.size} 项", countStyle).size.width +
            actionWidth("取消", cancelStyle) + maxOf(actionWidth("全不选"), actionWidth(selectLabel)) +
            2 * (QingjiSpacing.GapSm.roundToPx() + gap)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (constraints.maxWidth >= required) {
            QingjiTopBar(
                title,
                navigation = toggleAll,
                titleStyle = countStyle,
                horizontalPadding = QingjiSpacing.GapSm,
                actions = { cancel() },
            )
        } else {
            Column(Modifier.fillMaxWidth()) {
                QingjiBarTitle(
                    title,
                    Modifier.padding(horizontal = QingjiSpacing.PageHorizontal, vertical = QingjiSpacing.GapSm),
                    textStyle = countStyle,
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.GapSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    toggleAll()
                    Spacer(Modifier.weight(1f))
                    cancel()
                }
            }
        }
    }
}

@Composable
internal fun Selection.DeleteBar(
    controller: DeleteController?,
    after: () -> Unit = {},
    extra: (@Composable () -> Unit)? = null,
) {
    if (!active) return
    Surface(tonalElevation = 2.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (extra != null) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { extra() }
            TextButton(
                onClick = { controller?.request(ids) { close(); after() } },
                enabled = ids.isNotEmpty() && controller != null && !controller.pending,
                modifier = (if (extra != null) Modifier.weight(1f) else Modifier.fillMaxWidth())
                    .heightIn(min = 56.dp).testTag("deleteSelection"),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                DeleteIcon()
                Spacer(Modifier.width(8.dp))
                Text(ids.size.toString(), Modifier.clearAndSetSemantics { contentDescription = "删除选中的 ${ids.size} 项" })
            }
        }
    }
}

@Composable
internal fun Selection.Item(
    id: Long,
    enabled: Boolean = true,
    onSelect: () -> Unit = { if (active) toggle(id) else begin(id) },
    open: (() -> Unit)? = null,
    openLabel: String? = null,
    content: @Composable (checked: Boolean) -> Unit,
) {
    if (!active) {
        // open 为空表示该卡片本身不可点（无涟漪、无点击语义），只保留长按进入多选。
        val tap = if (open != null) {
            Modifier.combinedClickable(
                onClick = open, enabled = enabled, onClickLabel = openLabel,
                onLongClickLabel = "多选", onLongClick = onSelect,
            )
        } else {
            Modifier
                .pointerInput(enabled, id) { if (enabled) detectTapGestures(onLongPress = { onSelect() }) }
                .semantics { if (enabled) onLongClick(label = "多选") { onSelect(); true } }
        }
        Box(Modifier.fillMaxWidth().then(tap)) { content(false) }
        return
    }
    val checked = enabled && id in ids
    val color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .55f)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .then(if (checked) Modifier.background(color) else Modifier)
            .alpha(if (enabled) 1f else .45f)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox) { onSelect() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.size(48.dp))
        Box(Modifier.weight(1f)) { content(checked) }
    }
}
