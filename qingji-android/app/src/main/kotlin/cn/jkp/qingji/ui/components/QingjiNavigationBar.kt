package cn.jkp.qingji.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.designsystem.primitives.NavBarItemData

class QingjiNavigationItem(
    val label: String,
    val icon: @Composable () -> Unit,
    val onClick: () -> Unit,
    val selected: Boolean,
)

@Composable
fun QingjiNavigationBar(items: List<QingjiNavigationItem>, modifier: Modifier = Modifier) {
    QingjiDesign.components.NavigationBar(
        items = items.map { NavBarItemData(it.label, it.icon, it.onClick, it.selected) },
        modifier = modifier,
    )
}
