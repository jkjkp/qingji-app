package cn.jkp.qingji.agent.structured

import cn.jkp.qingji.domain.structured.ViewKind
import cn.jkp.qingji.domain.structured.CatalogView

/**
 * 来源校验：每个数据组件都必须绑定到本次请求目录中的视图，
 * 列、图型、正文标量和追问也只能取目录已有值。目录之外一律整次拒绝。
 */
internal object RenderBinder {

    fun bind(blocks: List<ModelBlock>, catalog: RenderCatalog?): ErrorCode? {
        for (block in blocks) {
            val error = when (block) {
                is ModelBlock.Text -> parts(block.parts, catalog)
                is ModelBlock.Quote -> parts(block.parts, catalog)
                is ModelBlock.BulletList -> null
                is ModelBlock.StaticTable -> if (catalog == null) null else ErrorCode.UNBOUND_TEXT
                is ModelBlock.Heading, ModelBlock.Divider -> null
                is ModelBlock.ViewTable -> {
                    val view = view(catalog, block.source, ViewKind.Table)
                    when {
                        view == null -> ErrorCode.UNBOUND_SOURCE
                        block.columns.any { it !in view.columns } -> ErrorCode.UNBOUND_COLUMN
                        else -> null
                    }
                }
                is ModelBlock.Metric ->
                    if (view(catalog, block.source, ViewKind.Metric) == null) ErrorCode.UNBOUND_SOURCE else null
                is ModelBlock.Chart -> {
                    val view = view(catalog, block.source, ViewKind.Chart)
                    when {
                        view == null -> ErrorCode.UNBOUND_SOURCE
                        block.style !in view.styles -> ErrorCode.UNBOUND_STYLE
                        else -> null
                    }
                }
                is ModelBlock.RecordList ->
                    if (view(catalog, block.source, ViewKind.RecordList) == null) ErrorCode.UNBOUND_SOURCE else null
                is ModelBlock.Reference ->
                    if (view(catalog, block.source, ViewKind.Reference) == null) ErrorCode.UNBOUND_SOURCE else null
                is ModelBlock.Actions -> when {
                    catalog == null -> null
                    catalog.suggestions.isEmpty() -> ErrorCode.UNBOUND_TEXT
                    block.prompts.any { it !in catalog.suggestions } -> ErrorCode.UNBOUND_TEXT
                    else -> null
                }
            }
            if (error != null) return error
        }
        return null
    }

    private fun parts(parts: List<MessagePart>, catalog: RenderCatalog?): ErrorCode? {
        for (part in parts) {
            when (part) {
                is MessagePart.Text -> Unit
                is MessagePart.Value ->
                    if (catalog?.values?.containsKey(part.name) != true) return ErrorCode.UNBOUND_SOURCE
            }
        }
        return null
    }

    private fun view(catalog: RenderCatalog?, alias: String, kind: ViewKind): CatalogView? =
        catalog?.views?.get(alias)?.takeIf { kind in it.allows }
}
