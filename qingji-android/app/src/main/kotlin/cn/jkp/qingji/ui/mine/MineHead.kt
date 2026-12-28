package cn.jkp.qingji.ui.mine

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiBarTitle
import cn.jkp.qingji.ui.components.QingjiIconButton
import cn.jkp.qingji.ui.theme.QingjiSpacing

@Composable
internal fun MineHead(onSearch: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = QingjiSpacing.TopBarHeight)
            .padding(start = QingjiSpacing.PageHorizontal, end = QingjiSpacing.GapSm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QingjiBarTitle("我的", Modifier.weight(1f))
        QingjiIconButton(ActionIcon.Search, "搜索记录", onClick = onSearch)
    }
}
