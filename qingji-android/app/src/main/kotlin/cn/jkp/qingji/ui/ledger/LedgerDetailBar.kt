package cn.jkp.qingji.ui.ledger

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiBarTitle
import cn.jkp.qingji.ui.components.deletion.QingjiDeleteButton
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.compactBarTitle

@Composable
internal fun LedgerDetailBar(
    busy: Boolean,
    onBack: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = QingjiSpacing.TopBarHeight)
            .padding(horizontal = QingjiSpacing.PageHorizontal),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
    ) {
        QingjiBackButton(onBack)
        QingjiBarTitle("编辑账目", Modifier.weight(1f), textStyle = MaterialTheme.typography.compactBarTitle)
        // 删除与待办详情一致：顶栏右侧直接显示错误色删除图标，点击仍进入确认弹窗。
        QingjiDeleteButton("删除账目", enabled = !busy, onClick = onDelete)
    }
}
