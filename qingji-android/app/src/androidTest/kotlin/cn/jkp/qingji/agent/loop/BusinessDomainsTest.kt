package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BusinessDomainsTest : ConversationLoopFixture() {
    private suspend fun afterRead(
        text: String, query: ToolCall, change: (JSONObject)->ToolCall,
    ): SessionTurn {
        val t=input(text)
        var n=0
        val model=Model { _,h,_ ->
            when (++n) {
                1 -> calls(query)
                2 -> calls(change(lastResult(h)))
                else -> error("调用被拒绝 ${lastResult(h)}")
            }
        }
        val before=snapshot()
        val review=TurnLoop(turns,tools,model,writes,clock).run(t.conversationId,t.id)
        assertTrue(review.detachedDraft)
        assertEquals(before,snapshot())
        return review
    }
    private fun JSONObject.first() = getJSONArray("items").getJSONObject(0)
    private fun JSONObject.version()="expectedVersion" to getLong("version")
    private fun ledgerQuery()=call("query_ledger","scope" to "all")

    @Test fun taskEditAndDeleteMustUseCurrentReadVersion() = scenario {
        timed()
        val q=call("query_tasks","keyword" to "拍子")
        val edit=afterRead("把拿拍子的备注改为带收据",q) { result ->
            val current=result.first()
            edit(current.getLong("id"),current.version(),"note" to "带收据")
        }
        submitNew(edit)
        assertEquals("带收据",taskList().single().note)
        val gone=afterRead("删除拿拍子",q) { result ->
            val current=result.first()
            call("propose_delete","kind" to "task","id" to current.getLong("id"),current.version())
        }
        submitNew(gone)
        assertTrue(taskList().isEmpty())
        undo(rows(gone).single())
        assertEquals("带收据",taskList().single().note)
    }

    @Test fun rememberedIdAndEvenCorrectVersionAreInsufficientWithoutThisTurnsRead() = scenario {
        timed()
        val item=taskList().single()
        val attempt=input("把那条待办改成今天")
        respond(attempt,calls(edit(item.id,"expectedVersion" to item.updateTime,"title" to "改名")),say("请核实目标。")) { n,h,_ ->
            if (n==1) assertTrue(lastResult(h).has("error"))
        }
        assertTrue(rows(attempt).isEmpty())
        assertEquals("取拍子",taskList().single().title)
    }

    @Test fun ideaCreateEditAndRead() = scenario {
        submitNew(posted(input("记录想法 试试地铁通勤"),idea("试试地铁通勤")))
        val q=call("query_ideas","keyword" to "地铁")
        val change=afterRead("改成骑车通勤",q) { result ->
            val current=result.first()
            edit(current.getLong("id"),current.version(),"content" to "骑车通勤",kind="idea")
        }
        submitNew(change)
        assertEquals("骑车通勤",ideaList().single().idea.content)
    }

    @Test fun editLedgerUsesFenAndRechecksTotals() = scenario {
        submitNew(posted(input("午餐37.65"),entry("37.65","title" to "午餐")))
        val change=afterRead("午餐记错了，改48.18",ledgerQuery()) { result ->
            assertEquals(3765L,result.getLong("expense_fen"))
            val current=result.first()
            edit(current.getLong("id"),current.version(),"amount" to "48.18",kind="entry")
        }
        submitNew(change)
        assertEquals(4818L,read(ledgerQuery()).getLong("expense_fen"))
    }

    @Test fun labelCreateRenameAndUsage() = scenario {
        val q=call("query_labels","kind" to "tag")
        val add=afterRead("新建标签 徒步",q) { label("tag","create","徒步") }
        submitNew(add)
        val change=afterRead("徒步改为远足",q) { result ->
            val tags=result.getJSONArray("tags")
            val row=(0 until tags.length()).map(tags::getJSONObject).single { it.getString("name")=="徒步" }
            assertEquals(0,row.getInt("usage"))
            label("tag","rename","徒步",row.version(),"newName" to "远足")
        }
        submitNew(change)
        assertTrue(tags().any { it.name=="远足" })
    }

    @Test fun titlePreviewOnlyUsesMissingRowsAndShowsNoBusinessChangeBeforeApproval() = scenario {
        submitNew(posted(input("咖啡12元"),entry("12","note" to "咖啡")))
        val params=JSONObject(config()).put("titlePreview",JSONObject().put("scope","all")).toString()
        val turn=input("预览补齐账目标题",config=params)
        val model=Model { _,h,d ->
            check("propose_entry" !in d.functionNames())
            val result=lastResult(h)
            check(!result.has("error")) { result.toString() }
            val item=result.first()
            calls(edit(item.getLong("id"),item.version(),"title" to "咖啡",kind="entry"))
        }
        val end=TurnLoop(turns,tools,model,writes,clock).run(turn.conversationId,turn.id)
        assertTrue(end.detachedDraft)
        assertEquals(1L,read(call("query_ledger","scope" to "all","want" to "title_audit")).getLong("missing"))
        submitNew(end)
        assertEquals(0L,read(call("query_ledger","scope" to "all","want" to "title_audit")).getLong("missing"))
    }

    @Test fun multiDomainBatchCommitsOnlySelection() = scenario {
        strict=false
        val preview=posted(input("买牛奶，记午餐，再记个灵感"),task("买牛奶"),entry("23"),idea("去公园"))
        val rows=rows(preview)
        submitNew(preview,setOf(rows[0].id,rows[2].id))
        assertEquals(1,ideaList().size)
        assertEquals(1,taskList().size)
        assertTrue(entries().isEmpty())
    }

    @Test fun weakTitleAuditVersionCannotPublishAnotherChange() = scenario {
        val bad=call("propose_edit","kind" to "entry","id" to 5L,"expectedVersion" to 6L,"title" to "不可执行")
        val turn=input("补齐")
        respond(turn,calls(call("query_ledger","scope" to "all","want" to "title_audit")),calls(bad),say("目前没有候选。"))
        assertTrue(rows(turn).isEmpty())
        assertTrue(entries().isEmpty())
    }
}
