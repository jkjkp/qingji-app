package cn.jkp.qingji.ui

import cn.jkp.qingji.ui.chat.chatAtRoot
import cn.jkp.qingji.ui.mine.mineAtRoot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomNavigationRulesTest {
    @Test fun mineRootOnlyAtOverview() {
        assertTrue(mineAtRoot("我的"))
        listOf("设置", "AI 模型", "厂商详情", "账单", "记账类别管理", "想法", "想法标签管理", "搜索")
            .forEach { assertFalse("子页 $it 不应显示底栏", mineAtRoot(it)) }
    }

    @Test fun chatRootOnlyWithoutDetailOrHistory() {
        assertTrue(chatAtRoot("", false))
        listOf("TODO", "LEDGER", "IDEA").forEach { assertFalse("详情 $it 不应显示底栏", chatAtRoot(it, false)) }
        assertFalse(chatAtRoot("", true))
    }
}
