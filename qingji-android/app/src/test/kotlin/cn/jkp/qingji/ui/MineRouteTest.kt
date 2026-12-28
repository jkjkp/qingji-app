package cn.jkp.qingji.ui

import cn.jkp.qingji.ui.navigation.MineRoute
import cn.jkp.qingji.ui.navigation.parentMineRoute
import org.junit.Assert.assertEquals
import org.junit.Test

class MineRouteTest {
    @Test
    fun nestedPagesReturnToParentLevel() {
        assertEquals(MineRoute.ReminderHealth, parentMineRoute(MineRoute.ReminderGuide))
        assertEquals(MineRoute.Settings, parentMineRoute(MineRoute.ReminderHealth))
        assertEquals(MineRoute.LlmProviders, parentMineRoute(MineRoute.LlmProviderDetail(1, "DeepSeek")))
        assertEquals(MineRoute.Settings, parentMineRoute(MineRoute.LlmProviders))
        assertEquals(MineRoute.Settings, parentMineRoute(MineRoute.LedgerCategories))
        assertEquals(MineRoute.Settings, parentMineRoute(MineRoute.IdeaTags))
        assertEquals(MineRoute.Settings, parentMineRoute(MineRoute.Appearance(fromSettings = true)))
    }

    @Test
    fun topLevelSubPagesReturnToOverview() {
        listOf(MineRoute.Settings, MineRoute.Ledger, MineRoute.Ideas, MineRoute.Appearance(fromSettings = false))
            .forEach { assertEquals(MineRoute.Root, parentMineRoute(it)) }
        assertEquals(MineRoute.Root, parentMineRoute(MineRoute.Root))
        assertEquals(MineRoute.Root, parentMineRoute(MineRoute.DayActivity("2026-12-16")))
    }
}
