package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.domain.interaction.draftPatch
import cn.jkp.qingji.domain.interaction.normalizeTaskTime
import java.time.LocalDateTime
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SemanticInputTest {
    private val now = LocalDateTime.parse("2026-12-26T21:13")
    @Test fun preservesConditionAndBrandEvenWhenModelRewritesBoth() {
        val text="明天去 Yonex 取拍子，下午三点穿好，三点后再去"
        val item=JSONObject().put("title","取件").put("note","去门店").put("explicit",true)
        assertNull(normalizeTaskTime(text,item,now))
        assertEquals("去 Yonex 取拍子",item.getString("title"))
        assertEquals("下午三点穿好，三点后再去",item.getString("note"))
        assertFalse(item.getBoolean("explicit"))
        assertEquals(true,clearWrite(text)?.errand)
        assertNull(clearWrite(text+"，顺便查一下支出"))
        assertNull(clearWrite("明天去银行取证，上午九点制好，九点后再去吗？"))
    }
    @Test fun mixedFieldsAndRepeatedFields() {
        fun parse(s:String)=requireNotNull(draftPatch("entry",JSONObject(),s,now))
        assertEquals(mapOf("title" to "午饭","note" to "两人，靠窗","amount" to "33.50"),
            parse("标题改为午饭，备注改成两人，靠窗，金额改为33.50").fields)
        assertEquals(mapOf("note" to "","title" to "午饭"),parse("清空备注，标题改成午饭").fields)
        for (text in listOf("标题改成午饭，金额改成负数","标题改成午饭，标题改为早餐")) {
            assertNotNull(parse(text).question)
            assertTrue(parse(text).fields.isEmpty())
        }
    }
    @Test fun timeRangeAndNote() {
        val patch=requireNotNull(draftPatch("task",JSONObject().put("startDate","2026-12-27").put("startTime","15:00"),
            "备注改为现场取，开始时间是3点，截止到7点",now))
        assertEquals("现场取",patch.fields["note"])
        assertEquals("19:00",patch.fields["dueTime"])
    }
}
