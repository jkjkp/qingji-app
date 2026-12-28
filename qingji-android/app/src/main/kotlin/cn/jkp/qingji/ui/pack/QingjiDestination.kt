package cn.jkp.qingji.ui.pack

import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.ui.navigation.MineRoute
import cn.jkp.qingji.ui.navigation.RecordTarget

/**
 * 跨 UI 包共享的统一路由键：任意界面外壳只需发出路由键，
 * 宿主优先走当前 UI 包的可选覆写，未覆写时自动回退共享二级页并套用当前设计系统。
 */
sealed interface QingjiDestination {
    data class Record(val target: RecordTarget, val manual: Boolean = true) : QingjiDestination
    data class Search(val initialKind: SearchKind? = null, val locked: Boolean = false) : QingjiDestination
    data class MineSub(val route: MineRoute) : QingjiDestination
    data class Chat(val initialChatId: String? = null) : QingjiDestination
    data object Tasks : QingjiDestination
}
