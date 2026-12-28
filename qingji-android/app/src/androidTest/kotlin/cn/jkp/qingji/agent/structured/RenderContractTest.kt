package cn.jkp.qingji.agent.structured

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** R2 契约：线上工具只含模型块，按目录与场景白名单收窄。 */
class RenderContractTest {

    @Test fun businessToolIsNarrowedToCatalog() {
        val catalog = RenderCatalog.parse(CATALOG).value()
        val tool = RenderContract.tool(catalog, ModelKind.entries.toSet())
        val function = tool.getJSONObject("function")
        assertEquals("render_message", function.getString("name"))

        val parameters = function.getJSONObject("parameters")
        assertFalse(parameters.getBoolean("additionalProperties"))
        val blocks = parameters.getJSONObject("properties").getJSONObject("blocks")
        assertEquals(24, blocks.getInt("maxItems"))
        val blocksSchema = blocks.getJSONObject("items").getJSONArray("oneOf")
        val types = blockTypes(blocksSchema)
        assertEquals(
            setOf("text", "heading", "list", "quote", "divider", "table", "metric", "chart", "actions"),
            types,
        )
        val schema = parameters.toString()
        for (kind in LocalKind.entries) assertFalse("不应下发本地组件 ${kind.wire}", schema.contains("\"${kind.wire}\""))

        val partOptions = properties(blocksSchema, "text")
            .getJSONObject("parts").getJSONObject("items").getJSONArray("oneOf")
        assertEquals(2, partOptions.length())
        assertEquals(listOf("summary"), partOptions.getJSONObject(1)
            .getJSONObject("properties").getJSONObject("value").getJSONArray("enum").strings())
        assertEquals(listOf("body"), properties(blocksSchema, "text")
            .getJSONObject("style").getJSONArray("enum").strings())
        assertEquals(listOf("total"), properties(blocksSchema, "metric")
            .getJSONObject("source").getJSONArray("enum").strings())
        assertEquals(listOf("categories"), properties(blocksSchema, "table")
            .getJSONObject("source").getJSONArray("enum").strings())
        assertEquals(
            listOf("name", "amount", "share"),
            properties(blocksSchema, "table").getJSONObject("columns").getJSONObject("items")
                .getJSONArray("enum").strings(),
        )
        assertEquals(
            listOf("bar", "pie"),
            properties(blocksSchema, "chart").getJSONObject("style").getJSONArray("enum").strings(),
        )
        assertEquals(
            listOf("对比上月同期", "查看餐饮明细"),
            properties(blocksSchema, "actions").getJSONObject("prompts").getJSONObject("items")
                .getJSONArray("enum").strings(),
        )
    }

    @Test fun plainToolAllowsStaticTableAndCode() {
        val requested = setOf(
            ModelKind.Text, ModelKind.Heading, ModelKind.List, ModelKind.Quote,
            ModelKind.Divider, ModelKind.Table, ModelKind.Actions,
        )
        val tool = RenderContract.tool(null, requested)
        val blocksSchema = tool.getJSONObject("function").getJSONObject("parameters")
            .getJSONObject("properties").getJSONObject("blocks").getJSONObject("items")
            .getJSONArray("oneOf")
        assertEquals(setOf("text", "heading", "list", "quote", "divider", "table", "actions"), blockTypes(blocksSchema))

        val text = properties(blocksSchema, "text")
        assertEquals(
            setOf("body", "code"),
            text.getJSONObject("style").getJSONArray("enum").strings().toSet(),
        )
        assertTrue(text.getJSONObject("parts").getJSONObject("items").has("oneOf"))

        val table = properties(blocksSchema, "table")
        assertFalse(table.has("source"))
        assertTrue(table.has("headers"))
        assertTrue(table.has("rows"))
    }

    @Test fun availableDropsComponentsWithoutSource() {
        val catalog = RenderCatalog.parse(CATALOG).value()
        assertEquals(
            setOf(
                ModelKind.Text, ModelKind.Heading, ModelKind.List, ModelKind.Quote, ModelKind.Divider,
                ModelKind.Table, ModelKind.Metric, ModelKind.Chart, ModelKind.Actions,
            ),
            RenderContract.available(catalog, ModelKind.entries.toSet()),
        )

        val plain = RenderCatalog.parse(
            """{"scope":"demo","views":{"total":{"label":"总额","allows":["metric"],"unit":"fen","value":100}}}""",
        ).value()
        assertEquals(
            setOf(ModelKind.Text, ModelKind.Quote, ModelKind.Metric),
            RenderContract.available(plain, setOf(ModelKind.Text, ModelKind.Quote, ModelKind.Metric, ModelKind.Table, ModelKind.Actions)),
        )
    }

    @Test fun promptStatesContract() {
        val catalog = RenderCatalog.parse(CATALOG).value()
        val prompt = RenderContract.prompt(catalog, ModelKind.entries.toSet())
        for (part in listOf("只调用一次", "render_message", "version=1", "summary", "字符串数组", "本次目录", "summary")) {
            assertTrue("提示词缺少 $part", prompt.contains(part))
        }
        assertTrue(prompt.contains("\"categories\""))
        assertFalse(prompt.contains("7500"))

        val plain = RenderContract.prompt(null, setOf(ModelKind.Text, ModelKind.Table))
        assertTrue(plain.contains("静态文字表格"))
    }

    private fun blockTypes(oneOf: JSONArray): Set<String> = (0 until oneOf.length()).map {
        oneOf.getJSONObject(it).getJSONObject("properties").getJSONObject("type").getString("const")
    }.toSet()

    private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

    private fun properties(oneOf: JSONArray, type: String): JSONObject = (0 until oneOf.length())
        .map { oneOf.getJSONObject(it) }
        .first { it.getJSONObject("properties").getJSONObject("type").getString("const") == type }
        .getJSONObject("properties")

    private fun <T> ParseResult<T>.value(): T {
        assertTrue("期望通过，实际 $this", this is ParseResult.Valid<*>)
        return (this as ParseResult.Valid<T>).value
    }

    private companion object {
        const val CATALOG = """{"scope":"demo","values":{"summary":"本月支出 100 元。"},"views":{
            "total":{"label":"本月支出","allows":["metric"],"unit":"fen","value":10000},
            "categories":{"label":"分类支出","allows":["table","chart"],"styles":["bar","pie"],
                "columns":["name","amount","share"],"rows":[["餐饮",7500,7500],["交通",2500,2500]]}},
            "suggestions":["对比上月同期","查看餐饮明细"]}"""
    }
}
