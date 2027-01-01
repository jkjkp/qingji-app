package cn.jkp.qingji.ui.ledger

import cn.jkp.qingji.ui.components.balanceText

import cn.jkp.qingji.data.ledger.CategoryAmount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 结余一个名字走正负：正数带「+」是剩下的，负数带「−」是花超的。 */
class BalanceWordingTest {
    @Test fun surplusKeepsAPlus() {
        assertEquals("+¥12.34", balanceText(1234))
    }

    @Test fun overspendTurnsNegative() {
        assertEquals("−¥5,520.00", balanceText(-552000))
    }

    @Test fun largeBalanceKeepsGrouping() {
        assertEquals("+¥1,234,567.89", balanceText(123456789))
    }

    @Test fun evenMonthCarriesNoSign() {
        assertEquals("¥0.00", balanceText(0))
    }
}

/** 分类占比超过 5 条时就地展开，不把人送去一个还不存在的分类页。 */
class CategoryPreviewTest {
    private fun rows(count: Int) = (1..count).map { CategoryAmount(it.toLong(), "类别$it", it * 100L) }.reversed()

    @Test fun shortListIgnoresTheToggle() {
        assertFalse(rows(3).size > CATEGORY_PREVIEW_COUNT)
        assertEquals(3, categoryPreview(rows(3), expanded = false).size)
    }

    @Test fun collapsedListKeepsTheBiggestFive() {
        val shown = categoryPreview(rows(12), expanded = false)
        assertEquals(CATEGORY_PREVIEW_COUNT, shown.size)
        assertEquals(listOf("类别12", "类别11", "类别10", "类别9", "类别8"), shown.map { it.name })
    }

    @Test fun expandedListShowsEveryCategoryInTheSameOrder() {
        val all = categoryPreview(rows(12), expanded = true)
        assertEquals(12, all.size)
        assertEquals("类别12", all.first().name)
        assertEquals("类别1", all.last().name)
    }

    @Test fun refundRowsKeepSqlOrder() {
        val mixed = listOf(CategoryAmount(1, "餐饮", 500), CategoryAmount(2, "购物", -900))
        assertEquals(mixed, categoryPreview(mixed, expanded = true))
    }
}
