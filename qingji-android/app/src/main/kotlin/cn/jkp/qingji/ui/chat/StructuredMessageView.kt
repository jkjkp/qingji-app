package cn.jkp.qingji.ui.chat


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.agent.structured.TextStyle
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.chartPoints
import cn.jkp.qingji.domain.structured.tableView

/**
 * 结构化回答的展示层：正文、代码、标题、列表、引用、分隔线、静态表格，
 * 以及目录驱动的指标、数据表、图表、记录列表与引用。
 * 正文直接排在内容区，不加气泡；指标、表格、图表与记录列表放进细描边数据卡，
 * 让数据和说明文字在页面上有明确边界。数据组件只读取传入的目录快照。
 */
@Composable
internal fun StructuredMessageView(
    blocks: List<ModelBlock>,
    modifier: Modifier = Modifier,
    catalog: RenderCatalog? = null,
    onOpen: ((String, Long) -> Unit)? = null,
    onPrompt: ((String) -> Unit)? = null,
    valueText: (String) -> String? = { null },
) {
    SelectionContainer {
        Column(
            modifier.fillMaxWidth().testTag("structured-message"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            var index = 0
            var previousData = false
            while (index < blocks.size) {
                val block = blocks[index]
                val next = blocks.getOrNull(index + 1)
                val chart = (block as? ModelBlock.Chart) ?: (next as? ModelBlock.Chart)
                val table = (block as? ModelBlock.ViewTable) ?: (next as? ModelBlock.ViewTable)
                val paired = chart?.let { catalog?.views?.get(it.source) }
                if (chart != null && table != null && chart.source == table.source && paired != null &&
                    chartPoints(paired, chart.style) != null && tableView(paired, table.columns) != null
                ) {
                    ChartBlock(paired, chart.style, table.columns)
                    index += 2
                    previousData = true
                } else if (block is ModelBlock.Metric) {
                    // 连续的指标合并成一条三列指标带，避免三个大数字各占一段高度。
                    val views = mutableListOf<CatalogView>()
                    while (index < blocks.size && blocks[index] is ModelBlock.Metric) {
                        catalog?.views?.get((blocks[index] as ModelBlock.Metric).source)?.let(views::add)
                        index++
                    }
                    if (views.isNotEmpty()) {
                        MetricStrip(views, if (previousData) 0.dp else PROSE_TO_CARD_GAP)
                        previousData = true
                    }
                } else {
                    val data = block.isDataBlock()
                    val gap = if (data && !previousData) PROSE_TO_CARD_GAP else 0.dp
                    if (gap > 0.dp) {
                        Column(Modifier.padding(top = gap)) {
                            StructuredBlock(block, catalog, onOpen, onPrompt, valueText)
                        }
                    } else {
                        StructuredBlock(block, catalog, onOpen, onPrompt, valueText)
                    }
                    previousData = data
                    index++
                }
            }
        }
    }
}

@Composable
private fun StructuredBlock(
    block: ModelBlock,
    catalog: RenderCatalog?,
    onOpen: ((String, Long) -> Unit)?,
    onPrompt: ((String) -> Unit)?,
    valueText: (String) -> String?,
) {
    val view: CatalogView? = when (block) {
        is ModelBlock.ViewTable -> catalog?.views?.get(block.source)
        is ModelBlock.Metric -> catalog?.views?.get(block.source)
        is ModelBlock.Chart -> catalog?.views?.get(block.source)
        is ModelBlock.RecordList -> catalog?.views?.get(block.source)
        is ModelBlock.Reference -> catalog?.views?.get(block.source)
        else -> null
    }
    when (block) {
        is ModelBlock.Text ->
            if (block.style == TextStyle.Code) CodeText(block) else BodyText(block, valueText)
        is ModelBlock.Heading -> HeadingText(block)
        is ModelBlock.BulletList -> ListBlock(block, valueText)
        is ModelBlock.Quote -> QuoteBlock(block, valueText)
        ModelBlock.Divider -> HorizontalDivider(
            Modifier.testTag("structured-divider"),
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        is ModelBlock.StaticTable -> DataCard(contentPadding = PaddingValues(0.dp)) { TableGrid(block.headers, block.rows) }
        is ModelBlock.ViewTable -> view?.let { ViewTableBlock(it, block.columns) }
        is ModelBlock.Metric -> Unit
        is ModelBlock.Chart -> view?.let { ChartBlock(it, block.style) }
        is ModelBlock.RecordList -> view?.let { RecordListBlock(it, onOpen) }
        is ModelBlock.Reference -> view?.let { ReferenceBlock(it, onOpen) }
        is ModelBlock.Actions -> ActionsBlock(block, onPrompt)
    }
}
