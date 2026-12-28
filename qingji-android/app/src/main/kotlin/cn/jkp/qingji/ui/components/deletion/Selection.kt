package cn.jkp.qingji.ui.components.deletion

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.QingjiBarAction
import cn.jkp.qingji.ui.components.QingjiBarTitle
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.barAction
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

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
    val cancelStyle = actionStyle.copy(fontWeight = SecondaryActionWeight)
    val countStyle = actionStyle.copy(fontWeight = FontWeight.SemiBold)
    val cancel: @Composable () -> Unit = { QingjiBarAction("取消", textStyle = cancelStyle, onClick = ::close) }
    val toggleAll: @Composable () -> Unit = {
        QingjiBarAction(
            if (all) "取消全选" else selectLabel,
            enabled = available.isNotEmpty(),
            textStyle = actionStyle,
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
            actionWidth("取消", cancelStyle) + maxOf(actionWidth("取消全选"), actionWidth(selectLabel)) +
            2 * (QingjiSpacing.PageHorizontal.roundToPx() + gap)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (constraints.maxWidth >= required) {
            QingjiTopBar(title, navigation = cancel, titleStyle = countStyle, actions = { toggleAll() })
        } else {
            Column(Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal)) {
                QingjiBarTitle(title, Modifier.padding(top = QingjiSpacing.GapSm), textStyle = countStyle)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    cancel()
                    Spacer(Modifier.weight(1f))
                    toggleAll()
                }
            }
        }
    }
}

@Composable
internal fun Selection.DeleteBar(controller: DeleteController?, after: () -> Unit = {}) {
    if (!active) return
    Surface(tonalElevation = 2.dp) {
        TextButton(
            onClick = { controller?.request(ids) { close(); after() } },
            enabled = ids.isNotEmpty() && controller != null && !controller.pending,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("deleteSelection"),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) {
            DeleteIcon()
            Spacer(Modifier.width(8.dp))
            Text(ids.size.toString(), Modifier.clearAndSetSemantics { contentDescription = "删除选中的 ${ids.size} 项" })
        }
    }
}

@Composable
internal fun Selection.Item(
    id: Long,
    enabled: Boolean = true,
    onSelect: () -> Unit = { if (active) toggle(id) else begin(id) },
    open: () -> Unit,
    content: @Composable (checked: Boolean) -> Unit,
) {
    if (!active) {
        Box(Modifier.fillMaxWidth().combinedClickable(
            onClick = open, enabled = enabled, onLongClickLabel = "多选", onLongClick = onSelect,
        )) { content(false) }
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
