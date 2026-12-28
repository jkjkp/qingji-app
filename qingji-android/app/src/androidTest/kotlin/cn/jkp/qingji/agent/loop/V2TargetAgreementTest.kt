package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.agent.DraftReference
import cn.jkp.qingji.data.conversation.session.V2DraftFixture
import org.junit.Assert.*
import org.junit.Test

class V2TargetAgreementTest : V2DraftFixture() {
    private fun unchanged(text:String, quoted:Boolean=false) = scenario {
        val a = newDraft("带杯子")
        val b = newDraft("取拍子",a.conversationId)
        val before = listOf(current(a),current(b))
        val row = ConversationIntake(turns,proposals).start(text,a.conversationId,"test",
            "https://example.invalid",params,if (quoted) DraftReference(b) else null)
        assertEquals("terminal",row.status)
        assertEquals(before,listOf(current(a),current(b)))
        assertTrue(saved().isEmpty())
    }
    @Test fun numberDisagreesWithQuote() = unchanged("取消第一份草稿",true)
    @Test fun nameDisagreesWithNumber() = unchanged("取消第一份取拍子草稿")
    @Test fun nameDisagreesWithExplicitNumber() = unchanged("取消第一份草稿，取拍子")
    @Test fun multipleNumbersCannotTargetFirst() = unchanged("取消第一份草稿和第二份草稿")
    @Test fun unknownNumberCannotFallBackToQuote() = unchanged("取消第十份草稿",true)
    @Test fun consistentReferenceCancelsOnlySecond() = scenario {
        val a=newDraft("带杯子")
        val b=newDraft("取拍子",a.conversationId)
        val before=current(a)
        ConversationIntake(turns,proposals).start("取消第二份草稿",a.conversationId,"test",
            "https://example.invalid",params,DraftReference(b))
        assertEquals("cancelled",current(b).decisionStatus)
        assertEquals(before,current(a))
    }
}
