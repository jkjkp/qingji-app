package cn.jkp.qingji.agent.structured

import org.json.JSONException
import org.json.JSONObject

/**
 * 展示快照：保存已校验的展示参数与当次目录，历史读取时不再请求模型或重跑 SQL。
 * 版本与 Room 版本独立；未知版本返回 null，由界面跳过而不是猜测内容。
 */
object StructuredSnapshots {
    const val KIND = "display"
    private const val VERSION = 1

    /** 无目录的普通解释只存参数，不写 catalog 字段；读取时目录为 null。 */
    data class Snapshot(val message: DisplayMessage, val catalog: RenderCatalog?)

    fun encode(arguments: String, catalog: RenderCatalog?): String = JSONObject()
        .put("version", VERSION)
        .put("arguments", arguments)
        .apply { catalog?.let { put("catalog", it.toLocalJson()) } }
        .toString()

    fun parse(payload: String?): Snapshot? {
        if (payload.isNullOrBlank()) return null
        val root = try {
            JSONObject(payload)
        } catch (_: JSONException) {
            return null
        }
        if (root.optInt("version") != VERSION) return null
        val arguments = root.optString("arguments")
        val catalog = root.optJSONObject("catalog")?.let { raw ->
            (RenderCatalog.parse(raw.toString()) as? ParseResult.Valid<RenderCatalog>)?.value ?: return null
        }
        val blocks = (StructuredProtocol.parseModelWire(arguments) as? ParseResult.Valid<List<ModelBlock>>)?.value
            ?: return null
        return Snapshot(DisplayMessage(blocks.map { DisplayBlock.Model(it) }), catalog)
    }

    /**
     * 提取历史结构化回复中的纯文本结论，用于下一轮模型上下文与长对话压缩：
     * 完整保留标题、正文、引用与列表，跳过表格/图表/指标卡和原始目录 JSON，
     * 仅对超长代码块做保护性截断。若整条回复只有纯数据卡，则退回卡片标题。
     */
    fun plainText(payload: String?, maxCodeChars: Int = 2000): String? =
        parse(payload)?.let { plainText(it, maxCodeChars) }

    /** 已解析快照直接提取纯文本，避免调用方为摘要和展示各解析一次。 */
    fun plainText(snapshot: Snapshot, maxCodeChars: Int = 2000): String? {
        val catalog = snapshot.catalog
        val lines = mutableListOf<String>()
        val cardLabels = mutableListOf<String>()
        snapshot.message.blocks.mapNotNull { (it as? DisplayBlock.Model)?.block }.forEach { block ->
            when (block) {
                is ModelBlock.Heading -> block.title.trim().takeIf { it.isNotEmpty() }?.let(lines::add)
                is ModelBlock.Text -> {
                    val raw = renderParts(block.parts, catalog).trim()
                    if (raw.isNotEmpty()) {
                        if (block.style == TextStyle.Code && raw.length > maxCodeChars) {
                            lines += raw.take(maxCodeChars) + "\n…（代码已省略）"
                        } else {
                            lines += raw
                        }
                    }
                }
                is ModelBlock.Quote -> renderParts(block.parts, catalog).trim().takeIf { it.isNotEmpty() }?.let(lines::add)
                is ModelBlock.BulletList -> block.items.forEachIndexed { i, parts ->
                    val text = renderParts(parts, catalog).trim()
                    if (text.isNotEmpty()) lines += if (block.ordered) "${i + 1}. $text" else "- $text"
                }
                is ModelBlock.ViewTable -> catalog?.views?.get(block.source)?.label?.takeIf { it.isNotBlank() }?.let(cardLabels::add)
                is ModelBlock.Chart -> catalog?.views?.get(block.source)?.label?.takeIf { it.isNotBlank() }?.let(cardLabels::add)
                is ModelBlock.Metric -> catalog?.views?.get(block.source)?.label?.takeIf { it.isNotBlank() }?.let(cardLabels::add)
                else -> Unit
            }
        }
        if (lines.isNotEmpty()) return lines.joinToString("\n")
        val labels = cardLabels.distinct()
        return if (labels.isEmpty()) null else "已展示：${labels.joinToString("、")}"
    }

    /** 验证覆盖所有模型可见文字，不沿用历史投影的代码截断与表格省略。 */
    internal fun forValidation(payload: String): String {
        val parsed=parse(payload) ?: return ""
        return buildList {
            add(plainText(parsed,Int.MAX_VALUE).orEmpty())
            for (block in parsed.message.blocks.mapNotNull { (it as? DisplayBlock.Model)?.block }) when (block) {
                is ModelBlock.StaticTable -> {
                    addAll(block.headers)
                    block.rows.forEach { addAll(it) }
                }
                is ModelBlock.Actions -> addAll(block.prompts)
                else -> Unit
            }
        }.joinToString("\n")
    }

    private fun renderParts(parts: List<MessagePart>, catalog: RenderCatalog?): String = buildString {
        parts.forEach { part ->
            when (part) {
                is MessagePart.Text -> append(part.text)
                is MessagePart.Value -> catalog?.values?.get(part.name)?.let(::append)
            }
        }
    }
}
