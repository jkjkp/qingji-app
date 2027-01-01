package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionCodec
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 验证实际历史工具、会话序列化及上下文预算，不依赖模型选择何时翻页。 */
class HistoryPageTest {
    private var state = SessionState("local",1)
    private val rounds = JSONArray()
    private val owner = SessionInteraction(1,state.id,1,2,"p","proposal",false,"pending","none",3,
        "batch","{}",createdTime=10,updatedTime=10)
    private val current = SessionTurn(2,state.id,"running",model="fixture",endpoint="local",
        params="""{"draftProtocol":3,"max":16384,"inputSeq":3}""",createTime=30,updateTime=30)

    private fun seed(count: Int = 50, text: String = "分项备注".repeat(75), user: String = "请安排这些事项") {
        state.applyEvent(current.copy(id=1,status="terminal",params="""{"draftProtocol":3,"inputSeq":1}"""))
        state.applyEvent(SessionMessage(1,state.id,1,1,"user","message","complete",
            content=user,createTime=10,updateTime=10))
        state.applyEvent(SessionMessage(2,state.id,1,2,"assistant","tool_call","complete",
            content="确认添加吗？",payload="{}",createTime=10,updateTime=10))
        state.applyEvent(owner)
        for (id in 1L..count.toLong()) {
            val fields = JSONObject().put("title","事项$id").put("note",text)
            val origin = JSONObject().put("source","user").put("messageId",1)
            val data = JSONObject().put("after",fields).put("sourceMessageId",1)
                .put("fieldOrigins",JSONObject().put("title",origin))
            state.applyEvent(SessionProposal(id,state.id,1,"call$id","propose_task","task",null,
                data.toString(),"placed",owner.batchId,createTime=10,updateTime=10))
        }
        state.applyEvent(current)
        state.applyEvent(SessionMessage(3,state.id,2,3,"user","message","complete",
            content="刚才最后一项是什么？",createTime=30,updateTime=30))
    }

    private fun reload() {
        val restored = SessionState(state.id,state.createdAt)
        for (event in state.turns.values + state.messages.values + state.interactions.values + state.proposals.values) {
            val wire = SessionCodec.encode(event,"tx").toString()
            restored.applyEvent(SessionCodec.decode(state.id,JSONObject(wire)))
        }
        state = restored
    }

    private fun read(args: JSONObject) = runBlocking {
        historyTools { it(ConversationMemory(state,current)) }
            .prepare(ToolCall("read",GET_HISTORY,args.toString())).run()
    }

    private fun page(args: JSONObject): JSONObject {
        val page = read(args)
        assertTrue("单页实际长度 ${page.toString().length}",page.toString().length<=8000)
        assertFalse(page.has("error"))
        val id = "read${rounds.length()}"
        val function = JSONObject().put("name",GET_HISTORY).put("arguments",args.toString())
        val call = JSONObject().put("id",id).put("type","function").put("function",function)
        // 累积完整轮次，压缩发生后仍须拿到本轮刚读取的内容及其续读参数。
        rounds.put(JSONObject().put("role","assistant").put("content","")
            .put("tool_calls",JSONArray().put(call))).put(JSONObject().put("role","tool")
            .put("tool_call_id",id).put("content",page.toString()))
        val packet = requireNotNull(ConversationMemory(state,current).compose(JSONArray(),rounds)).messages
        val result = JSONObject(packet.getJSONObject(packet.length()-1).getString("content"))
        assertFalse(result.optBoolean("truncated"))
        assertTrue(result.getBoolean("historical"))
        return result
    }

    private fun JSONObject.row(id: Long): JSONObject {
        val items = getJSONArray("items")
        return List(items.length()) { items.getJSONObject(it) }.single { it.getLong("messageId")==id }
    }

    private fun collect(first: JSONObject) {
        var response = first
        val ids = mutableListOf<Long>()
        val cursors = mutableSetOf<String>()
        while (true) {
            val row = response.row(owner.messageId)
            val facts = row.getJSONArray("facts")
            assertTrue(facts.length()>0)
            repeat(facts.length()) {
                val fact = facts.getJSONObject(it)
                ids.add(fact.getLong("proposalId"))
                assertEquals(owner.revision,fact.getInt("revision"))
                assertEquals(1L,fact.getJSONObject("fieldOrigins").getJSONObject("title").getLong("messageId"))
                assertEquals("事项${ids.last()}",fact.getJSONObject("fields").getString("title"))
            }
            val args = row.optJSONObject("nextFacts") ?: break
            assertEquals("page",response.getString("coverage"))
            assertTrue(cursors.add(args.toString()) && cursors.size<=50)
            if (cursors.size==1) reload()
            response = page(args)
        }
        assertTrue(cursors.isNotEmpty())
        assertEquals("complete",response.getString("coverage"))
        assertEquals((1L..50L).toList(),ids)
    }

    @Test fun largeCardHasBoundedPagesAndNoLossAfterReload() {
        seed()
        collect(page(JSONObject().put("messageId",owner.messageId)))
    }

    @Test fun relatedCardAlsoFitsWhenItIsTheFirstRowOnTheNextPage() {
        seed(user="先".repeat(4096))
        val first = page(JSONObject().put("subject",1))
        assertEquals("page",first.getString("coverage"))
        val related = if (first.has("nextBeforeSeq"))
            page(JSONObject().put("subject",1).put("beforeSeq",first.getLong("nextBeforeSeq"))) else first
        collect(related)
    }

    @Test fun changedVersionRejectsOldCursorInsteadOfMixingFacts() {
        seed()
        val next = read(JSONObject().put("messageId",2)).row(2).optJSONObject("nextFacts")
        assertNotNull("必须提供逐项续读参数",next)
        state.applyEvent(owner.copy(revision=4,updatedTime=20))
        val stale = read(requireNotNull(next))
        assertEquals("stale",stale.getString("coverage"))
        assertTrue(stale.has("error"))
        assertFalse(stale.has("items"))
        val fresh = page(JSONObject().put("messageId",2))
        assertEquals(4,fresh.row(2).getJSONArray("facts").getJSONObject(0).getInt("revision"))
    }

    @Test fun oneSmallCardKeepsOriginalMessageAndFactShape() {
        seed(1,"带收据")
        val result = page(JSONObject().put("subject",1))
        assertEquals("complete",result.getString("coverage"))
        assertEquals(2,result.getJSONArray("items").length())
        assertEquals("请安排这些事项",result.row(1).getString("text"))
        val row = result.row(2)
        assertFalse(row.has("nextFacts"))
        assertEquals("带收据",row.getJSONArray("facts").getJSONObject(0).getJSONObject("fields").getString("note"))
    }

    @Test fun cursorCannotChangeMessagePositionOrModeOrSurviveCancellation() {
        seed()
        val args = page(JSONObject().put("messageId",2)).row(2).getJSONObject("nextFacts")
        fun altered(key: String,value: Any) = JSONObject(args.toString()).put(key,value)
        val cursor = args.getString("factCursor")
        for (bad in listOf(altered("messageId",1),altered("messageId",3),
            altered("beforeSeq",3),altered("offset",0),altered("subject",1),
            altered("factCursor",cursor+"x"),altered("factCursor",0),altered("factCursor",""))) {
            val result = read(bad)
            assertTrue(result.has("error"))
            assertFalse(result.has("items"))
        }
        state.applyEvent(owner.copy(decisionStatus="cancelled",updatedTime=20))
        assertEquals("stale",read(args).getString("coverage"))
    }

    @Test fun oversizedSingleFactCanBeReassembledWithoutChangingFields() {
        val note = "🏸\"\\\n".repeat(1600)
        seed(1,note)
        val first = page(JSONObject().put("messageId",2)).row(2)
        assertFalse(first.has("facts"))
        val value = StringBuilder()
        var next = first.getJSONObject("nextFacts")
        var count = 0
        while (true) {
            val row = page(next).row(2)
            assertFalse(row.has("facts"))
            val fragment = row.getJSONObject("factFragment")
            assertEquals(value.length,fragment.getInt("offset"))
            val text = fragment.getString("text")
            assertTrue(text.isNotEmpty() && !text.last().isHighSurrogate())
            value.append(text)
            assertTrue(++count<=32)
            if (fragment.getBoolean("complete")) {
                assertFalse(row.has("nextFacts"))
                break
            }
            next = row.getJSONObject("nextFacts")
        }
        assertTrue(count>1)
        val result = JSONObject(value.toString())
        assertEquals(1L,result.getLong("proposalId"))
        assertEquals(note,result.getJSONObject("fields").getString("note"))
    }

    @Test fun longEscapedOriginalIsBoundedByEncodedSizeAndRemainsReadable() {
        val user = "换行\n引号\"斜线\\🏸".repeat(1000)
        seed(1,user=user)
        var args = JSONObject().put("messageId",1)
        val text = StringBuilder()
        while (true) {
            val result = page(args)
            assertTrue(result.toString().length<=4096)
            val row = result.row(1)
            assertEquals(text.length,row.getInt("offset"))
            val part = row.getString("text")
            assertTrue(part.isNotEmpty() && !part.last().isHighSurrogate())
            text.append(part)
            if (!row.has("nextOffset")) break
            assertEquals(text.length,row.getInt("nextOffset"))
            args = JSONObject().put("messageId",1).put("offset",text.length)
        }
        assertEquals(user,text.toString())
    }
}
