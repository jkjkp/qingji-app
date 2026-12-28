package cn.jkp.qingji.domain.structured

import cn.jkp.qingji.domain.structured.CatalogCell
import cn.jkp.qingji.domain.structured.CatalogRecord
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.domain.structured.ViewKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** R5：目录快照格式化与取数，覆盖 T08 数值口径与 T09 越权列。 */
class StructuredDisplayTest {

    @Test fun amountsKeepSignAndGroupDigits() {
        assertEquals("¥0.00", formatFen(0))
        assertEquals("¥100.00", formatFen(10_000))
        assertEquals("−¥25.50", formatFen(-2_550))
        assertEquals("¥1,234,567.89", formatFen(123_456_789))
        assertEquals("−¥123,456,789.01", formatFen(-12_345_678_901))
    }

    @Test fun basisPointsShowPercentWithoutDividingAgain() {
        assertEquals("75%", formatBasisPoints(7_500))
        assertEquals("12.34%", formatBasisPoints(1_234))
        assertEquals("0%", formatBasisPoints(0))
        assertEquals("−5%", formatBasisPoints(-500))
    }

    @Test fun metricUsesCatalogValueAndUnit() {
        assertEquals("¥100.00", metricView(metric(unit = "fen", value = 10_000))?.valueText)
        assertEquals("75%", metricView(metric(unit = "basis_points", value = 7_500))?.valueText)
        assertEquals("100", metricView(metric(unit = "count", value = 100))?.valueText)
        assertNull(metricView(metric(unit = "fen", value = 10_000).copy(allows = setOf(ViewKind.Chart))))
        assertNull(metricView(metric(unit = null, value = 10_000)))
    }

    @Test fun tableDropsUnauthorizedColumnsAndFormatsCells() {
        val view = table()
        val display = tableView(view, listOf("name", "memo", "amount", "share"))!!
        assertEquals(listOf("分类", "支出", "占比"), display.columns.map { it.label })
        assertEquals(listOf("餐饮", "¥75.00", "75%"), display.rows.first())
        assertEquals(listOf("交通", "¥25.00", "25%"), display.rows.last())
        assertTrue(display.rows.flatten().none { it.contains("memo") })
    }

    @Test fun tableHandlesZeroNegativeAndLargeAmounts() {
        val view = table(
            rows = listOf(
                listOf(CatalogCell.Text("零"), CatalogCell.Amount(0), CatalogCell.Amount(0)),
                listOf(CatalogCell.Text("退款"), CatalogCell.Amount(-2_550), CatalogCell.Amount(-2_550)),
                listOf(CatalogCell.Text("大额"), CatalogCell.Amount(123_456_789), CatalogCell.Amount(7_500)),
            ),
        )
        val display = tableView(view, view.columns)!!
        assertEquals(listOf("零", "¥0.00", "0%"), display.rows[0])
        assertEquals(listOf("退款", "−¥25.50", "−25.5%"), display.rows[1])
        assertEquals(listOf("大额", "¥1,234,567.89", "75%"), display.rows[2])
    }

    @Test fun tableReturnsNullWhenNoRequestedColumnIsAllowed() {
        assertNull(tableView(table(), listOf("memo")))
        assertNull(tableView(table().copy(allows = setOf(ViewKind.Chart)), listOf("name")))
    }

    @Test fun chartReadsLabelValueAndShareFromCatalog() {
        val view = table()
        val bar = chartPoints(view, ChartStyle.Bar)!!
        assertEquals(listOf("餐饮", "交通"), bar.map { it.label })
        assertEquals(listOf(7_500L, 2_500L), bar.map { it.value })
        assertEquals(listOf(7_500L, 2_500L), bar.map { it.shareBp })
        assertNull(chartPoints(view, ChartStyle.Line))
    }

    @Test fun pieRejectsNegativeOrEmptyTotals() {
        val negative = table(
            rows = listOf(
                listOf(CatalogCell.Text("餐饮"), CatalogCell.Amount(7_500), CatalogCell.Amount(7_500)),
                listOf(CatalogCell.Text("退款"), CatalogCell.Amount(-2_500), CatalogCell.Amount(-2_500)),
            ),
        )
        assertNull(chartPoints(negative, ChartStyle.Pie))
        assertTrue(chartPoints(negative, ChartStyle.Bar)!!.isNotEmpty())

        val zero = table(rows = listOf(listOf(CatalogCell.Text("空"), CatalogCell.Amount(0), CatalogCell.Amount(0))))
        assertNull(chartPoints(zero, ChartStyle.Pie))

        assertNull(chartPoints(table(rows = emptyList()), ChartStyle.Bar))
    }

    @Test fun recordsAndReferenceStayInsideTheirView() {
        val record = CatalogRecord(7, "LEDGER", "早餐", "12 月 13 日 08:00")
        val records = table().copy(allows = setOf(ViewKind.RecordList), records = listOf(record))
        assertEquals(listOf(record), recordList(records))
        assertNull(recordList(records.copy(allows = setOf(ViewKind.Table))))

        val reference = table().copy(allows = setOf(ViewKind.Reference), records = listOf(record))
        assertEquals(record, referenceRecord(reference))
        assertNull(referenceRecord(reference.copy(records = emptyList())))
    }

    private fun metric(unit: String?, value: Long?) = CatalogView(
        alias = "total",
        label = "本月支出",
        allows = setOf(ViewKind.Metric),
        unit = unit,
        value = value,
    )

    private fun table(rows: List<List<CatalogCell>> = listOf(
        listOf(CatalogCell.Text("餐饮"), CatalogCell.Amount(7_500), CatalogCell.Amount(7_500)),
        listOf(CatalogCell.Text("交通"), CatalogCell.Amount(2_500), CatalogCell.Amount(2_500)),
    )) = CatalogView(
        alias = "categories",
        label = "分类支出",
        allows = setOf(ViewKind.Table, ViewKind.Chart),
        columns = listOf("name", "amount", "share"),
        styles = setOf(ChartStyle.Bar, ChartStyle.Pie),
        rows = rows,
        labels = mapOf("name" to "分类", "amount" to "支出", "share" to "占比"),
        formats = mapOf("amount" to "fen", "share" to "basis_points"),
    )
}
