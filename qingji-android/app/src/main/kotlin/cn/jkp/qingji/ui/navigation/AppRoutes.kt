package cn.jkp.qingji.ui.navigation

/** 可在对话页、搜索结果与深链中统一打开的记录详情目标。 */
sealed interface RecordTarget {
    data class Task(val id: Long) : RecordTarget
    data class Ledger(val id: Long) : RecordTarget
    data class Idea(val id: Long) : RecordTarget

    companion object {
        /** 旧协议里的 kind 字符串（TODO / LEDGER / IDEA）到类型安全路由的映射。 */
        fun fromKind(kind: String, id: Long): RecordTarget? = when (kind) {
            "TODO" -> Task(id)
            "LEDGER" -> Ledger(id)
            "IDEA" -> Idea(id)
            else -> null
        }
    }
}

/** 「我的」标签页内部的二级路由；由顶层 MineHost 保存与返回。 */
sealed interface MineRoute {
    data object Root : MineRoute
    data object ReminderHealth : MineRoute
    data object ReminderGuide : MineRoute
    data object Settings : MineRoute
    data class Appearance(val fromSettings: Boolean = false) : MineRoute
    data object Ledger : MineRoute
    data object LedgerCategories : MineRoute
    data object Ideas : MineRoute
    data object IdeaTags : MineRoute
    data object LlmProviders : MineRoute
    data class LlmProviderDetail(val id: Long, val name: String) : MineRoute
    data class DayActivity(val day: String) : MineRoute
}

/** 嵌套页面逐级回退：厂商详情 → 模型服务 → 设置 → 我的；记账类别管理与想法标签管理属于设置子页；某天操作直接回我的。 */
fun parentMineRoute(route: MineRoute): MineRoute = when (route) {
    is MineRoute.LlmProviderDetail -> MineRoute.LlmProviders
    MineRoute.ReminderGuide -> MineRoute.ReminderHealth
    MineRoute.ReminderHealth -> MineRoute.Settings
    MineRoute.LlmProviders -> MineRoute.Settings
    MineRoute.LedgerCategories -> MineRoute.Settings
    MineRoute.IdeaTags -> MineRoute.Settings
    is MineRoute.Appearance -> if (route.fromSettings) MineRoute.Settings else MineRoute.Root
    else -> MineRoute.Root
}
