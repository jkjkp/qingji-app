package cn.jkp.qingji.ui.tasks

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.R
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiBarAction
import cn.jkp.qingji.ui.components.QingjiBarTitle
import cn.jkp.qingji.ui.components.QingjiIconButton
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.barAction


/** 视图抽屉内容（日/周/月/年均为探索视图，入口手势已关闭，仅保留结构）。 */
@Composable
internal fun TaskViewDrawerContent(view: String, onSelectView: (String) -> Unit, onClose: () -> Unit) {
    ModalDrawerSheet(Modifier.widthIn(max = 320.dp).fillMaxHeight()) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            QingjiBarTitle("待办视图", Modifier.weight(1f))
            QingjiBarAction("关闭", Modifier.semantics { contentDescription = "关闭视图抽屉" },
                textStyle = MaterialTheme.typography.barAction.copy(fontWeight = SecondaryActionWeight), onClick = onClose)
        }
        listOf("日", "周", "月", "年").forEach { name ->
            NavigationDrawerItem(
                label = { Text(if (name == "日") "日 · 时间分节" else "$name · 探索视图") },
                selected = view == name,
                onClick = { onSelectView(name) },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        Text("选择日、周、月或年查看待办，点关闭返回列表。",
            Modifier.padding(24.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 待办页顶部：标题、新建、列表 / 周视图切换与搜索。 */
@Composable
internal fun TasksHeader(
    onOpenSearch: () -> Unit,
    onNew: (() -> Unit)?,
    weekVisible: Boolean,
    onToggleWeek: (() -> Unit)?,
    calendarMenu: @Composable () -> Unit = {},
) {
    FlowRow(
        Modifier.fillMaxWidth().heightIn(min = QingjiSpacing.TopBarHeight)
            .padding(start = QingjiSpacing.PageHorizontal, end = QingjiSpacing.GapSm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QingjiBarTitle("待办")
            calendarMenu()
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onNew != null) {
                QingjiIconButton(ActionIcon.Add, "新建", onClick = onNew)
            }
            if (onToggleWeek != null) {
                IconButton(onClick = onToggleWeek) {
                    Icon(
                        painterResource(if (weekVisible) R.drawable.ic_task_list else R.drawable.ic_calendar),
                        contentDescription = if (weekVisible) "切换到列表视图" else "切换到周视图",
                    )
                }
            }
            QingjiIconButton(ActionIcon.Search, "搜索待办", onClick = onOpenSearch)
        }
    }
}
