package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.data.conversation.session.V2DraftFixture
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** B 组经过生产输入入口。每个场景独立数据库，比较事件、草稿和真实业务行。 */
class V2RoutingTest : V2DraftFixture() {
    private suspend fun send(cid: String, text: String) =
        ConversationIntake(turns,proposals).start(text,cid,"test","https://example.invalid",params)

    private fun distinct(text: String) = scenario {
        val old = newDraft("带杯子")
        val before = rows(old)
        val turn = send(old.conversationId,text)
        assertEquals("running",turn.status)
        assertNotEquals(old.turnId,turn.id)
        assertFalse(JSONObject(turn.params!!).has("draftTarget"))
        assertEquals(before,rows(old))
        assertTrue(current(old).draftSuspended)
        assertEquals(text,events(old).last().content)
        assertTrue(saved().isEmpty())
    }

    @Test fun B001_errandWithConditions() = distinct("明天去yonex取拍子，下午三点穿好，三点后再去")
    @Test fun B002_twoEndpoints() = distinct("后天下午两点到五点去图书馆还书")
    @Test fun B003_morning() = distinct("明早8点送孩子")
    @Test fun B004_reminder() = distinct("提醒我今晚9点买牛奶")
    @Test fun B005_addNamed() = distinct("新增待办，下午3点开会")
    @Test fun B006_expense() = distinct("中午吃面花了23元")
    @Test fun B007_idea() = distinct("记下想法：开发一个时间组件")
    @Test fun B008_deadline() = distinct("周五交报告，最迟下午五点")
    @Test fun B009_repeat() = distinct("每周一早上八点跑步")
    @Test fun B010_newPlace() = distinct("明天去银行取卡，上午九点后去")

    @Test fun B011_ledgerRead() = distinct("查一下昨天的支出")
    @Test fun B012_taskRead() = distinct("明天有哪些待办？")
    @Test fun B013_ideaSearch() = distinct("查一下我的读书想法")
    @Test fun B014_greeting() = distinct("你好")
    @Test fun B015_advice() = distinct("怎么合理安排运动时间")
    @Test fun B016_namedRecord() = distinct("把买牛奶的时间改为明天八点")
    @Test fun B017_otherDomain() = distinct("今天一共花了多少钱？")
    @Test fun B018_switchExplicitly() = distinct("换个话题，聊聊睡眠")
    @Test fun B019_dateQuery() = distinct("下周三下午有几项安排")
    @Test fun B020_categoryRead() = distinct("列出账目类别")

    private fun resume(name: String, text: String) = scenario {
        val a = newDraft(name)
        val b = newDraft("另一件事",a.conversationId)
        val untouched = rows(b)
        db.sessions.store.trimCache()
        send(a.conversationId,text)
        assertFalse(current(a).draftSuspended)
        assertTrue(current(b).draftSuspended)
        assertEquals(untouched,rows(b))
        assertEquals(name,fields(a).getString("title"))
        assertEquals(1,events(a).count { it.role=="user" && it.content==text })
        assertTrue(saved().isEmpty())
    }

    @Test fun B021_resumeWithTitle() = resume("取票","继续取票")
    @Test fun B022_withDraftWord() = resume("取件","恢复取件草稿")
    @Test fun B023_titleInQuotes() = resume("打球","回到「打球」")
    @Test fun B024_withPriorReference() = resume("去yonex取拍子","继续刚才取拍子的待办")
    @Test fun B025_editByName() = resume("买菜","继续买菜，备注改成青菜")
    @Test fun B026_timeInTitle() = resume("下午开会","继续下午开会的草稿")
    @Test fun B027_caseInsensitive() = resume("去YONEX取球拍","恢复去yonex取球拍")
    @Test fun B028_explicitEarlier() = resume("交申请表","继续修改交申请表")
    @Test fun B029_firstDraft() = resume("带钥匙","恢复第一份草稿")
    @Test fun B030_longName() = resume("准备明天出差所需的全部票据","回到准备明天出差所需的全部票据")

    private fun clarify(text:String, title:String="买菜", other:String=title) = scenario {
        val a = newDraft(title)
        val b = newDraft(other,a.conversationId)
        val originals = listOf(current(a),current(b))
        val before = rows(a)+rows(b)
        val answer = send(a.conversationId,text)
        assertEquals("terminal",answer.status)
        assertEquals(originals,listOf(current(a),current(b)))
        assertEquals(before,rows(a)+rows(b))
        val pair = events(b).takeLast(2)
        assertEquals(text,pair.first().content)
        assertEquals("assistant",pair.last().role)
        val question=pair.last().content.orEmpty()
        assertTrue(question,"哪一项" in question && title in question && other in question)
        assertFalse(question,"草稿" in question || "顶部" in question)
        assertTrue(saved().isEmpty())
    }

    @Test fun B031_sameName() = clarify("恢复买菜")
    @Test fun B032_equalNameAndCancel() = clarify("取消买菜草稿")
    @Test fun B033_ambiguousOld() = clarify("继续之前的草稿")
    @Test fun B034_caseFoldCollision() = clarify("继续yonex","YONEX","yonex")
    @Test fun B035_multipleTargets() = clarify("继续买菜和买药","买菜","买药")
    @Test fun B036_ambiguousTitleEdit() = clarify("买菜的标题改成购物")
    @Test fun B037_unknownName() = clarify("恢复不存在的草稿")
    @Test fun B038_ambiguousTime() = clarify("买菜改为下午5点")
    @Test fun B039_missingIndex() = clarify("恢复第三份草稿")
    @Test fun B040_ambiguousVerification() = clarify("买菜草稿保存了吗")
}
