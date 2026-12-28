package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V3ProposalEvidenceTest {
    private val state = SessionState("local",1)
    private val input = SessionMessage(id=7,seq=9,role="user",kind="message",content="加入拿拍子",turnId=2,
        payload="""{"role":"user","content":"加入拿拍子","draftProtocol":3}""",
        conversationId="local",status="complete",createTime=4,updateTime=4)
    private val config = JSONObject().put("draftProtocol",3).put("inputSeq",9).put("autoEligible",true)
    private val owner = SessionTurn(id=2,conversationId="local",status="running",model="offline",endpoint="",
        params=config.toString(),createTime=4,updateTime=4)
    private val action = ToolCallInput("act","propose_task","{}")

    init {
        state.applyEvent(owner)
        state.applyEvent(input.copy(id=4,seq=4,role="assistant"))
        state.applyEvent(input.copy(id=5,seq=5,kind="interaction_response",actionKey="clicked"))
        state.applyEvent(input)
    }

    private fun args(source: String = "user", id: Any? = 7) =
        JSONObject().put("title","拿拍子").put("explicit",true)
            .put("fieldOrigins",JSONObject().put("title",JSONObject().put("source",source).put("messageId",id)))

    private fun prepare(request: JSONObject): SessionProposal {
        val check = DraftEvidence(state,owner,input,action,request,false)
        val fields = JSONObject(request.toString())
        check.checkFields("task",fields)
        fields.put("startReminder",true)
        val data = JSONObject().put("before",JSONObject()).put("after",fields)
        check.attach(data,null)
        return SessionProposal(conversationId="local",turnId=2,requestId="request",tool=action.name,targetType="task",
            payload=data.toString(),status="placed",batchId="batch",createTime=4,updateTime=4)
    }

    @Test fun identityMustBeAnExistingIntegerUserMessageInScope() {
        state.applyEvent(input.copy(id=8,seq=10))
        for (id in listOf(null,4,5,8,9,"7",7.1)) assertThrows(IllegalArgumentException::class.java) { prepare(args(id=id)) }
        assertEquals(7L,JSONObject(prepare(args()).payload).getLong("sourceMessageId"))
    }

    @Test fun onlyApplicationCanAssertManualDefaultAndRecordOrigins() {
        for (name in listOf("manual","default","record","assistant"))
            assertThrows(IllegalArgumentException::class.java) { prepare(args(name)) }
        val data = JSONObject(prepare(args("model",null)).payload)
        assertEquals("model",data.getJSONObject("fieldOrigins").getJSONObject("title").getString("source"))
        assertEquals("default",data.getJSONObject("fieldOrigins").getJSONObject("startReminder").getString("source"))
    }

    @Test fun injectedTargetAndConflictingReminderRepresentationsFailClosed() {
        for (key in listOf("id","kind","version","payload","decisionStatus","tagIds","selected"))
            assertThrows(IllegalArgumentException::class.java) { prepare(args().put(key,"injected")) }
        assertThrows(IllegalArgumentException::class.java) {
            prepare(args().put("reminderPlan","{}").put("startReminder",true))
        }
    }

    @Test fun noMetadataLeaksToBusinessFieldsOrIndependentReview() = runBlocking {
        val row = prepare(args())
        val json = JSONObject(row.payload)
        val fields = json.getJSONObject("after")
        assertFalse(fields.has("explicit") || fields.has("fieldOrigins"))
        val check = requireNotNull(state.reviewFor(owner,action,row,input) { false })
        check.fields.put("title","外部修改")
        assertEquals("拿拍子",check.fields.getString("title"))
        assertFalse(check.fields.has("fieldOrigins"))
        assertFalse(check.matches(state.reviewFor(owner,action.copy(id="other"),row,input) { false }))
    }

    @Test fun modelOrContextCannotSupplyExecutionConsent() = runBlocking {
        for (source in listOf("context","model")) {
            assertNull(state.reviewFor(owner,action,prepare(args(source)),input) { false })
        }
        assertNull(state.reviewFor(owner,action,prepare(args().put("note","备忘")),input) { false })
        assertNull(state.reviewFor(owner,action,prepare(args()),input) { true })
        assertNull(state.reviewFor(owner,action,prepare(args().put("explicit",false)),input) { false })
    }

    @Test fun unrecognizedPayloadCannotQualifyAsPlainText() = runBlocking {
        val row = prepare(args())
        assertNull(state.reviewFor(owner,action,row,input.copy(payload=null)) { false })
        for ((field,value) in listOf("draftProtocol" to 4,"draftProtocol" to "3","role" to "assistant",
            "content" to "另一条输入","option_id" to 1,"type" to "option_selected")) {
            val payload=JSONObject(input.payload!!).put(field,value).toString()
            assertNull(state.reviewFor(owner,action,row,input.copy(payload=payload)) { false })
        }
    }

    @Test fun eligibilityMustBeRecheckedBeforeCommit() = runBlocking {
        val row = prepare(args())
        assertNotNull(state.reviewFor(owner,action,row,input) { false })
        state.applyEvent(input.copy(id=8,seq=10,content="改成明天"))
        assertNull(state.reviewFor(owner,action,row,input) { false })
    }

    @Test fun retryOptionAnswerAndImageCannotReuseInitialReview() = runBlocking {
        val row = prepare(args())
        assertNull(state.reviewFor(owner,action,row,input.copy(actionKey="clicked")) { false })
        val mixed = JSONObject().put("role","user").put("content",JSONArray().put(JSONObject().put("type","image_url")))
        assertNull(state.reviewFor(owner,action,row,input.copy(payload=mixed.toString())) { false })
        val retry = owner.copy(params=config.put("autoEligible",false).toString())
        state.applyEvent(retry)
        assertNull(state.reviewFor(retry,action,row,input) { false })
        assertNull(state.reviewFor(owner,action,row,input) { false })
    }

    @Test fun callMustBeUniqueAndMatchItsRecordedResult() {
        val reply = JSONObject().put("role","assistant").put("tool_calls",JSONArray().put(
            JSONObject().put("id","act").put("function",JSONObject().put("name",action.name))))
        val result = JSONObject().put("role","tool").put("tool_call_id","act")
        state.checkProposalCalls(owner,listOf(action),listOf(reply,result))
        assertThrows(IllegalArgumentException::class.java) {
            state.checkProposalCalls(owner,listOf(action),listOf(reply,JSONObject(result.toString()).put("tool_call_id","other")))
        }
        state.applyEvent(input.copy(id=8,seq=10,role="tool",toolCallId="act"))
        assertThrows(IllegalArgumentException::class.java) {
            state.checkProposalCalls(owner,listOf(action),listOf(reply,result))
        }
    }
}
