package cn.jkp.qingji.agent.structured

import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.domain.structured.CatalogCell
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** R2 契约：16 类组件正反例、根与 display 权限隔离、文档示例与 Kotlin 模型一致。 */
class StructuredProtocolTest {

    @Test fun modelRootAcceptsElevenKinds() {
        val blocks = StructuredProtocol.parseModel(MODEL_ROOT).value()
        assertEquals(
            listOf(
                ModelKind.Text, ModelKind.Heading, ModelKind.List, ModelKind.Quote, ModelKind.Divider,
                ModelKind.Table, ModelKind.Table, ModelKind.Metric, ModelKind.Chart,
                ModelKind.RecordList, ModelKind.Reference, ModelKind.Actions,
            ),
            blocks.map { it.kind },
        )
        val text = blocks.first() as ModelBlock.Text
        assertEquals(TextStyle.Body, text.style)
        assertEquals(MessagePart.Text("先看结论", bold = true), text.parts[0])
        assertEquals(MessagePart.Value("summary"), text.parts[1])
    }

    @Test fun displayRootAcceptsFiveLocalKinds() {
        val display = StructuredProtocol.parseDisplay(DISPLAY_ROOT).value()
        assertEquals(8, display.blocks.size)
        assertEquals(
            listOf(
                LocalKind.Proposal, LocalKind.Choice, LocalKind.Form, LocalKind.Notice, LocalKind.Result,
            ),
            display.blocks.filterIsInstance<DisplayBlock.Local>().map { it.block.kind },
        )
        assertEquals("r_one", display.blocks.filterIsInstance<DisplayBlock.Local>().last().block.ref)
    }

    @Test fun modelRootRejectsLocalKinds() {
        for (kind in LocalKind.entries) {
            val json = """{"version":1,"blocks":[{"type":"${kind.wire}","ref":"p_one"}]}"""
            assertEquals(kind.wire, ErrorCode.LOCAL_NOT_ALLOWED, StructuredProtocol.parseModel(json).code())
        }
    }

    @Test fun invalidExamplesAreRejected() {
        val cases = listOf(
            Case("text 样式未知", """{"type":"text","style":"markdown","parts":[{"text":"甲"}]}""", ErrorCode.FIELD_INVALID),
            Case("code 加粗", """{"type":"text","style":"code","parts":[{"text":"甲","bold":true}]}""", ErrorCode.FIELD_INVALID),
            Case("text 空片段", """{"type":"text","style":"body","parts":[]}""", ErrorCode.FIELD_INVALID),
            Case("text 空白内容", """{"type":"text","style":"body","parts":[{"text":"   "}]}""", ErrorCode.FIELD_INVALID),
            Case("text 片段多字段", """{"type":"text","style":"body","parts":[{"text":"甲","value":"summary"}]}""", ErrorCode.FIELD_INVALID),
            Case("heading 层级越界", """{"type":"heading","level":4,"title":"标题"}""", ErrorCode.FIELD_INVALID),
            Case("heading 空标题", """{"type":"heading","level":1,"title":""}""", ErrorCode.FIELD_INVALID),
            Case("list ordered 非布尔", """{"type":"list","ordered":"yes","items":[[{"text":"甲"}]]}""", ErrorCode.FIELD_INVALID),
            Case("list 空项", """{"type":"list","ordered":false,"items":[]}""", ErrorCode.FIELD_INVALID),
            Case("quote 空片段", """{"type":"quote","parts":[]}""", ErrorCode.FIELD_INVALID),
            Case("divider 多余字段", """{"type":"divider","title":"线"}""", ErrorCode.FIELD_UNKNOWN),
            Case("视图表重复列", """{"type":"table","source":"categories","columns":["name","name"]}""", ErrorCode.DUPLICATE),
            Case("视图表七列", """{"type":"table","source":"categories","columns":["a","b","c","d","e","f","g"]}""", ErrorCode.FIELD_INVALID),
            Case("静态表行宽不一致", """{"type":"table","headers":["甲","乙"],"rows":[["一"]]}""", ErrorCode.FIELD_INVALID),
            Case("表格两种形状混用", """{"type":"table","source":"categories","columns":["name"],"headers":["甲"],"rows":[["一"]]}""", ErrorCode.FIELD_UNKNOWN),
            Case("metric 来源非法", """{"type":"metric","source":"Total"}""", ErrorCode.FIELD_INVALID),
            Case("chart 图型未知", """{"type":"chart","source":"categories","style":"area"}""", ErrorCode.FIELD_INVALID),
            Case("record_list 缺来源", """{"type":"record_list"}""", ErrorCode.FIELD_MISSING),
            Case("reference 来源非字符串", """{"type":"reference","source":1}""", ErrorCode.FIELD_INVALID),
            Case("actions 四条", """{"type":"actions","prompts":["一","二","三","四"]}""", ErrorCode.FIELD_INVALID),
            Case("actions 重复", """{"type":"actions","prompts":["一","一"]}""", ErrorCode.DUPLICATE),
            Case("actions 缺字段", """{"type":"actions"}""", ErrorCode.FIELD_MISSING),
            Case("未知组件", """{"type":"image","source":"total"}""", ErrorCode.UNKNOWN_BLOCK),
        )
        for (case in cases) {
            assertEquals(case.name, case.code, StructuredProtocol.parseModel(root(case.block)).code())
        }
    }

    @Test fun rootShapeIsStrict() {
        assertEquals(ErrorCode.BAD_VERSION, StructuredProtocol.parseModel("""{"version":2,"blocks":[]}""").code())
        assertEquals(ErrorCode.FIELD_UNKNOWN, StructuredProtocol.parseModel("""{"version":1,"blocks":[],"extra":1}""").code())
        assertEquals(ErrorCode.FIELD_MISSING, StructuredProtocol.parseModel("""{"version":1}""").code())
        assertEquals(ErrorCode.BAD_JSON, StructuredProtocol.parseModel("""{"version":1,"blocks":[""").code())
        assertEquals(ErrorCode.TOO_MANY_BLOCKS, StructuredProtocol.parseModel(root(manyBlocks(25))).code())
        assertEquals(ErrorCode.TOO_MANY_BLOCKS, StructuredProtocol.parseDisplay("""{"version":1,"blocks":[${manyBlocks(49)}]}""").code())
    }

    @Test fun localRefsAreValidatedInDisplayOnly() {
        assertEquals(
            ErrorCode.FIELD_INVALID,
            StructuredProtocol.parseDisplay("""{"version":1,"blocks":[{"type":"proposal","ref":"P-One"}]}""").code(),
        )
        assertEquals(
            ErrorCode.FIELD_UNKNOWN,
            StructuredProtocol.parseDisplay("""{"version":1,"blocks":[{"type":"notice","ref":"n_one","text":"本地"}]}""").code(),
        )
        assertEquals(
            ErrorCode.FIELD_MISSING,
            StructuredProtocol.parseDisplay("""{"version":1,"blocks":[{"type":"result"}]}""").code(),
        )
    }

    @Test fun wireListIsMappedBeforeValidation() {
        val wire = """{"version":1,"blocks":[{"type":"list","ordered":false,"items":["甲","乙"]}]}"""
        val mapped = StructuredProtocol.parseModelWire(wire).value()
        val list = mapped.single() as ModelBlock.BulletList
        assertEquals(
            listOf(listOf(MessagePart.Text("甲")), listOf(MessagePart.Text("乙"))),
            list.items,
        )
        assertEquals(ErrorCode.FIELD_INVALID, StructuredProtocol.parseModel(wire).code())
    }

    @Test fun documentExamplesMatchKotlinTypes() {
        val fences = jsonFences(doc())
        assertEquals(4, fences.size)

        // Schema 的 localBlock 定义也含 proposal 字样，先按 $schema 排除，再按根字段分类。
        val schema = JSONObject(fences.first { it.contains("\"${'$'}schema\"") })
        val defs = schema.getJSONObject("${'$'}defs")
        assertEquals(ModelKind.entries.map { it.wire }.toSet(), blockTypes(defs.getJSONObject("modelBlock")))
        assertEquals(LocalKind.entries.map { it.wire }.toSet(), blockTypes(defs.getJSONObject("localBlock")))

        val examples = fences.filter { !it.contains("\"${'$'}schema\"") }
        assertEquals(3, examples.size)
        val catalog = RenderCatalog.parse(examples.first { it.contains("\"scope\"") }).value()
        assertEquals("demo", catalog.scope)
        assertEquals("本月支出 100 元。", catalog.values["summary"])
        assertEquals(
            listOf(CatalogCell.Text("餐饮"), CatalogCell.Amount(7500), CatalogCell.Amount(7500)),
            catalog.views.getValue("categories").rows.first(),
        )
        val hint = catalog.promptJson().toString()
        assertFalse(hint.contains("7500"))
        assertFalse(hint.contains("本月支出 100 元。"))

        val display = examples.first { it.contains("\"proposal\"") }
        StructuredProtocol.parseDisplay(display).value()
        assertEquals(ErrorCode.LOCAL_NOT_ALLOWED, StructuredProtocol.parseModel(display).code())

        val model = examples.first { it != display && it.contains("\"blocks\"") }
        assertTrue(StructuredProtocol.parseModel(model).value().isNotEmpty())

        val jsonl = Regex("```jsonl\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL).find(doc())?.groupValues?.get(1)
        assertTrue(jsonl != null)
        val lines = jsonl!!.trim().lines()
        assertEquals("""{"version":1}""", lines.first())
        val blocks = JSONArray()
        lines.drop(1).forEach { blocks.put(JSONObject(it)) }
        assertEquals(2, StructuredProtocol.parseModel(
            JSONObject().put("version", 1).put("blocks", blocks).toString(),
        ).value().size)
    }

    private fun blockTypes(block: JSONObject): Set<String> {
        val array = block.getJSONArray("oneOf")
        return (0 until array.length()).map {
            array.getJSONObject(it).getJSONObject("properties").getJSONObject("type").getString("const")
        }.toSet()
    }

    private fun jsonFences(text: String): List<String> =
        Regex("```json\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL).findAll(text).map { it.groupValues[1] }.toList()

    private fun manyBlocks(count: Int): String =
        (1..count).joinToString(",") { """{"type":"divider"}""" }

    private fun root(block: String) = """{"version":1,"blocks":[$block]}"""

    private fun doc(): String = InstrumentationRegistry.getInstrumentation().context.assets
        .open("Agent结构化消息协议.md").bufferedReader().use { it.readText() }

    private data class Case(val name: String, val block: String, val code: ErrorCode)

    private fun <T> ParseResult<T>.value(): T {
        assertTrue("期望通过，实际 $this", this is ParseResult.Valid<*>)
        return (this as ParseResult.Valid<T>).value
    }

    private fun <T> ParseResult<T>.code(): ErrorCode {
        assertTrue("期望拒绝，实际通过", this is ParseResult.Invalid)
        return (this as ParseResult.Invalid).code
    }

    private companion object {
        const val MODEL_ROOT = """{"version":1,"blocks":[
            {"type":"text","style":"body","parts":[{"text":"先看结论","bold":true},{"value":"summary"}]},
            {"type":"heading","level":1,"title":"标题"},
            {"type":"list","ordered":false,"items":[[{"text":"甲"}],[{"text":"乙","bold":true}]]},
            {"type":"quote","parts":[{"text":"引用"}]},
            {"type":"divider"},
            {"type":"table","source":"categories","columns":["name","amount"]},
            {"type":"table","headers":["项目","说明"],"rows":[["甲","说明"],["乙","说明"]]},
            {"type":"metric","source":"total"},
            {"type":"chart","source":"categories","style":"bar"},
            {"type":"record_list","source":"tasks"},
            {"type":"reference","source":"entry"},
            {"type":"actions","prompts":["查看明细","对比上月"]}
        ]}"""

        const val DISPLAY_ROOT = """{"version":1,"blocks":[
            {"type":"heading","level":2,"title":"核对"},
            {"type":"text","style":"body","parts":[{"text":"请核对这笔购物支出。"}]},
            {"type":"proposal","ref":"p_one"},
            {"type":"choice","ref":"c_one"},
            {"type":"form","ref":"f_one"},
            {"type":"notice","ref":"n_one"},
            {"type":"result","ref":"r_one"},
            {"type":"divider"}
        ]}"""
    }
}
