package cn.jkp.qingji.ui.tasks

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import cn.jkp.qingji.ui.components.deletion.Entry
import cn.jkp.qingji.ui.components.deletion.Selection
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.designsystem.primitives.StatusTabData

/** 顶部三个状态标签：进行中 / 已逾期 / 已完成；由当前设计系统渲染器决定下划线或磨砂胶囊样式。 */
@Composable
internal fun StatusTabs(
    doing: Int,
    over: Int,
    done: Int,
    active: String,
    selection: Selection,
    pageProgress: (() -> Float)? = null,
    onPick: (String) -> Unit,
) {
    val count = when (active) {
        "over" -> over
        "done" -> done
        else -> doing
    }
    QingjiDesign.components.StatusTabStrip(
        tabs = listOf(
            StatusTabData("doing", "进行中", doing),
            StatusTabData("over", "已逾期", over, alertDot = true),
            StatusTabData("done", "已完成", done, showCount = false),
        ),
        activeKey = active,
        trailing = { selection.Entry(enabled = count > 0, textStyle = MaterialTheme.typography.labelLarge) },
        onPick = onPick,
        pageProgress = pageProgress,
    )
}
