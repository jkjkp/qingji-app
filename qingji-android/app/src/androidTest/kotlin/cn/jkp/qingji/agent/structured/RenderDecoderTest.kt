package cn.jkp.qingji.agent.structured

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** R3：C 模式解码、限额、来源校验与错误映射，对应 T01–T05。 */
class RenderDecoderTest {

    @Test fun t01FragmentedArgumentsMatchWholePacket() {
        val whole = decode(BUSINESS_ARGS).value()
        val heading = whole.blocks.first() as DisplayBlock.Model
        assertEquals("😀 本月消费", (heading.block as ModelBlock.Heading).title)

        val joined = StringBuilder()
        var chunk = 1
        var index = 0
        while (index < BUSINESS_ARGS.length) {
            val end = minOf(index + chunk, BUSINESS_ARGS.length)
            joined.append(BUSINESS_ARGS, index, end)
            index = end
            chunk = chunk % 7 + 1
        }
        assertEquals(BUSINESS_ARGS, joined.toString())
        val fragmented = RenderDecoder.decodeArguments(joined.toString(), CATALOG, ALLOWED).value()
        assertEquals(whole, fragmented)
    }

    @Test fun t02TruncatedOrMixedResponsesAreNeverReady() {
        val cuts = listOf(1, 10, BUSINESS_ARGS.length / 3, BUSINESS_ARGS.length / 2, BUSINESS_ARGS.length - 2)
        for (cut in cuts) {
            val outcome = RenderDecoder.decodeArguments(BUSINESS_ARGS.substring(0, cut), CATALOG, ALLOWED)
            assertTrue("截断 $cut 不应通过", outcome is RenderOutcome.Rejected)
        }
        assertEquals(RenderErrorCode.INCOMPLETE, decode(BUSINESS_ARGS, finish = "length").code())
        assertEquals(RenderErrorCode.INCOMPLETE, decode(BUSINESS_ARGS, finish = "stop").code())
        assertEquals(RenderErrorCode.MIXED_CONTENT, decode(BUSINESS_ARGS, content = "说明").code())
        assertEquals(RenderErrorCode.INCOMPLETE, decode(BUSINESS_ARGS, calls = emptyList()).code())
        assertEquals(RenderErrorCode.UNKNOWN_TOOL, decode(BUSINESS_ARGS, name = "propose_entry").code())
        assertEquals(
            RenderErrorCode.MULTIPLE_CALLS,
            RenderDecoder.decode(
                Completion.Success("", listOf(call(BUSINESS_ARGS), call(BUSINESS_ARGS, "call_2")), "tool_calls"),
                CATALOG,
                ALLOWED,
            ).code(),
        )

        val crlf = "{\r\n\"version\":1,\r\n\"blocks\":[{\"type\":\"heading\",\"level\":1,\"title\":\"标题\"}]\r\n}"
        assertTrue(RenderDecoder.decodeArguments(crlf, CATALOG, ALLOWED) is RenderOutcome.Ready)
    }

    @Test fun t03LimitsAndRawScanRejectSafely() {
        assertEquals(RenderErrorCode.BAD_VERSION, decodeArgs(version2()).code())
        assertEquals(
            RenderErrorCode.DUPLICATE,
            decodeArgs("""{"version":1,"version":1,"blocks":[{"type":"divider"}]}""").code(),
        )
        assertEquals(
            RenderErrorCode.DUPLICATE,
            decodeArgs("""{"version":1,"blocks":[{"type":"divider","title":"a","tit\u006ce":"b"}]}""").code(),
        )
        assertEquals(
            RenderErrorCode.INVALID_SHAPE,
            decodeArgs("""{"version":1,"blocks":[{"type":"divider"}],"extra":1}""").code(),
        )
        assertEquals(
            RenderErrorCode.INVALID_SHAPE,
            decodeArgs("""{"version":1,"blocks":[{"type":"text","style":"body","parts":[{"text":""}]}]}""").code(),
        )
        assertEquals(RenderErrorCode.TOO_DEEP, decodeArgs("""{"version":1,"blocks":[{"type":"divider"}],"x":${nested(12)}}""").code())
        assertEquals(RenderErrorCode.TOO_LONG, decodeArgs(largeTotal()).code())
        assertEquals(RenderErrorCode.TOO_LONG, decodeArgs(largeBlock()).code())

        for (outcome in listOf(
            decodeArgs(version2()),
            decodeArgs("""{"version":1,"blocks":[{"type":"proposal","ref":"p_one"}]}"""),
            decodeArgs(largeTotal()),
        )) {
            assertSafe(outcome)
        }
    }

    @Test fun t04LocalBlocksAndForgedSourcesAreRejected() {
        assertEquals(RenderErrorCode.LOCAL_BLOCK, decodeArgs("""{"version":1,"blocks":[{"type":"proposal","ref":"p_one"}]}""").code())
        assertEquals(RenderErrorCode.LOCAL_BLOCK, decodeArgs("""{"version":1,"blocks":[{"type":"result","ref":"r_one"}]}""").code())
        assertEquals(
            RenderErrorCode.UNBOUND_SOURCE,
            decodeArgs("""{"version":1,"blocks":[{"type":"reference","source":"entry_42"}]}""").code(),
        )
        assertEquals(
            RenderErrorCode.UNBOUND_SOURCE,
            decodeArgs("""{"version":1,"blocks":[{"type":"metric","source":"missing"}]}""").code(),
        )
        assertEquals(
            RenderErrorCode.UNBOUND_COLUMN,
            decodeArgs("""{"version":1,"blocks":[{"type":"table","source":"categories","columns":["name","memo"]}]}""").code(),
        )
        assertEquals(
            RenderErrorCode.UNBOUND_STYLE,
            decodeArgs("""{"version":1,"blocks":[{"type":"chart","source":"categories","style":"line"}]}""").code(),
        )
        assertEquals(
            RenderErrorCode.UNBOUND_TEXT,
            decodeArgs("""{"version":1,"blocks":[{"type":"actions","prompts":["删除这笔"]}]}""").code(),
        )
        assertEquals(
            RenderErrorCode.UNBOUND_TEXT,
            decodeArgs("""{"version":1,"blocks":[{"type":"table","headers":["项"],"rows":[["手写"]]}]}""").code(),
        )
        // 有目录时仍放行自由正文与列表，以便组织自然语言解读与多域结果。
        assertTrue(
            decodeArgs("""{"version":1,"blocks":[{"type":"text","style":"body","parts":[{"text":"本月小结："},{"value":"summary"}]},{"type":"list","ordered":false,"items":["完成洗牙"]}]}""").isReady(),
        )
        // 解码层不持有交互或提案仓库，拒绝路径没有可登记的对象。
        for (json in listOf(
            """{"version":1,"blocks":[{"type":"proposal","ref":"p_one"}]}""",
            """{"version":1,"blocks":[{"type":"choice","ref":"c_one"}]}""",
        )) {
            assertFalse(decodeArgs(json).isReady())
        }
    }

    @Test fun t05ContentIsNeverParsedForComponents() {
        val fenced = "```json\n$BUSINESS_ARGS\n```"
        val fake = "<tool_call>{\"name\":\"render_message\"}</tool_call>"
        for (text in listOf(BUSINESS_ARGS, fenced, fake, "已记录 129 元")) {
            val outcome = decode(BUSINESS_ARGS, content = text)
            assertEquals(RenderErrorCode.MIXED_CONTENT, outcome.code())
            assertSafe(outcome)
        }
        val textOnly = RenderDecoder.decode(Completion.Success(fenced, emptyList(), "stop"), CATALOG, ALLOWED)
        assertEquals(RenderErrorCode.INCOMPLETE, textOnly.code())
        assertSafe(textOnly)
    }

    @Test fun plainModeAcceptsFreeTextButNotValues() {
        val allowed = RenderContract.available(null, ModelKind.entries.toSet())
        assertEquals(
            setOf(
                ModelKind.Text, ModelKind.Heading, ModelKind.List, ModelKind.Quote,
                ModelKind.Divider, ModelKind.Table, ModelKind.Actions,
            ),
            allowed,
        )
        val plain = """{"version":1,"blocks":[
            {"type":"text","style":"body","parts":[{"text":"先做重要的事","bold":true}]},
            {"type":"list","ordered":true,"items":["第一步","第二步"]},
            {"type":"table","headers":["概念","说明"],"rows":[["A","甲"]]}
        ]}"""
        assertTrue(RenderDecoder.decodeArguments(plain, null, allowed) is RenderOutcome.Ready)
        assertEquals(
            RenderErrorCode.UNBOUND_SOURCE,
            RenderDecoder.decodeArguments(
                """{"version":1,"blocks":[{"type":"text","style":"body","parts":[{"value":"summary"}]}]}""",
                null,
                allowed,
            ).code(),
        )
        assertEquals(
            RenderErrorCode.OUT_OF_SCOPE,
            RenderDecoder.decodeArguments(
                """{"version":1,"blocks":[{"type":"chart","source":"categories","style":"bar"}]}""",
                null,
                allowed,
            ).code(),
        )
    }

    @Test fun userMessagesNeverLeakProtocol() {
        val samples = listOf(
            decodeArgs(version2()),
            decodeArgs("""{"version":1,"blocks":[{"type":"proposal","ref":"p_one"}]}"""),
            decodeArgs("""{"version":1,"blocks":[{"type":"reference","source":"entry_42"}]}"""),
            decodeArgs(largeBlock()),
            decode(BUSINESS_ARGS, content = BUSINESS_ARGS),
        )
        for (outcome in samples) {
            val message = outcome.userMessage()
            assertTrue("应给出中文提示", message.isNotEmpty())
            for (leak in listOf("{", "}", "proposal", "render_message", "json", "schema", "version")) {
                assertFalse("不应回显 $leak", message.contains(leak, ignoreCase = true))
            }
        }
    }

    private fun version2() = """{"version":2,"blocks":[{"type":"divider"}]}"""

    private fun nested(depth: Int) = "[".repeat(depth) + "]".repeat(depth)

    private fun largeTotal(): String {
        val block = """{"type":"text","style":"body","parts":[{"text":"${"甲".repeat(3000)}"}]}"""
        return """{"version":1,"blocks":[${List(24) { block }.joinToString(",")}]}"""
    }

    private fun largeBlock(): String =
        """{"version":1,"blocks":[{"type":"text","style":"body","parts":[{"text":"${"甲".repeat(6000)}"}]}]}"""

    private fun decodeArgs(json: String, allowed: Set<ModelKind> = ALLOWED) =
        RenderDecoder.decodeArguments(json, CATALOG, allowed)

    private fun decode(
        arguments: String,
        content: String = "",
        finish: String = "tool_calls",
        name: String = "render_message",
        calls: List<ToolCall> = listOf(call(arguments, name = name)),
    ) = RenderDecoder.decode(Completion.Success(content, calls, finish), CATALOG, ALLOWED)

    private fun call(arguments: String, id: String = "call_1", name: String = "render_message") =
        ToolCall(id, name, arguments)

    private fun RenderOutcome.value(): DisplayMessage {
        assertTrue("期望通过，实际 $this", this is RenderOutcome.Ready)
        return (this as RenderOutcome.Ready).message
    }

    private fun RenderOutcome.code(): RenderErrorCode? {
        assertTrue("期望拒绝，实际 $this", this is RenderOutcome.Rejected)
        return (this as RenderOutcome.Rejected).code
    }

    private fun assertSafe(outcome: RenderOutcome) {
        assertFalse("拒绝路径不应产生展示", outcome.isReady())
        if (outcome is RenderOutcome.Rejected) {
            assertTrue(outcome.detail.isNotEmpty())
        }
    }

    private companion object {
        val CATALOG: RenderCatalog = (RenderCatalog.parse("""{"scope":"demo","values":{"summary":"本月支出 100 元。"},
            "views":{"total":{"label":"本月支出","allows":["metric"],"unit":"fen","value":10000},
            "categories":{"label":"分类支出","allows":["table","chart"],"styles":["bar","pie"],
                "columns":["name","amount","share"],"rows":[["餐饮",7500,7500]]},
            "tasks":{"label":"今日待办","allows":["record_list"]},
            "entry":{"label":"单条账目","allows":["reference"]}},
            "suggestions":["对比上月同期","查看餐饮明细"]}""") as ParseResult.Valid<RenderCatalog>).value

        val ALLOWED = RenderContract.available(CATALOG, ModelKind.entries.toSet())

        const val BUSINESS_ARGS = """{"version":1,"blocks":[
            {"type":"heading","level":2,"title":"😀 本月消费"},
            {"type":"text","style":"body","parts":[{"value":"summary"}]},
            {"type":"metric","source":"total"},
            {"type":"table","source":"categories","columns":["name","amount"]},
            {"type":"chart","source":"categories","style":"pie"},
            {"type":"record_list","source":"tasks"},
            {"type":"reference","source":"entry"},
            {"type":"actions","prompts":["对比上月同期","查看餐饮明细"]}
        ]}"""
    }
}
