package cn.jkp.qingji.data.conversation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class V3QuestionDefinitionTest {
    private fun read(options: String) = QuestionDefinition.read("""{"question":"金额和类别？","options":$options}""")
    private val first = """{"id":"choice_37","label":"其他金额","value":"existing"}"""
    private val second = """{"id":"custom","label":"换一种","value":"manual","action":"enter_amount"}"""

    @Test fun typedMetadataSurvivesRoundTripRegardlessOfQuestionOrLabel() {
        val row = read("[$first,$second]")
        assertEquals("select", row.options[0].action)
        assertNull(row.options[0].categoryId)
        assertEquals("existing", row.options[0].value)
        assertEquals("enter_amount", row.options[1].action)
        assertEquals(row, QuestionDefinition.read(row.json("tool-call").toString()))
    }

    @Test fun legacyStringOptionsAreOpaqueEvenWhenTheyLookLikeOperations() {
        val parsed = read("""["确认添加","其他金额","跳过"]""")
        assertEquals(listOf("option_1", "option_2", "option_3"), parsed.options.map { it.id })
        assertTrue(parsed.options.all { it.action == "select" && it.value == it.label && it.categoryId == null })
    }

    @Test fun freeFormQuestionCanOmitOptions() {
        val parsed = QuestionDefinition.read("""{"question":"晚饭时间想几点收到提醒？"}""")
        assertTrue(parsed.options.isEmpty())
        assertEquals(parsed, QuestionDefinition.read(parsed.json("call").toString()))
    }

    @Test fun categoryComesOnlyFromAnExplicitIntegerId() {
        val row = read("""[$first,{"id":"other","label":"交通","value":"travel","category_id":41}]""")
        assertEquals(41L, row.options[1].categoryId)
        assertEquals(row, QuestionDefinition.read(row.json("id").toString()))
    }

    @Test fun malformedActionsAndAmbiguousIdsFailClosed() {
        listOf(
            "[$first]", "[$first,$first]", "null", "{}", "[1,2]",
            """["甲","乙","丙","丁","戊"]""", """["甲","  "]""", """["甲","甲"]""",
            """[$first,{"id":"choice_37","label":"乙","value":"yes"}]""",
            """[$first,{"id":"other","label":"乙","action":"delete","value":"yes"}]""",
            """[$first,{"id":"other","label":"乙","value":"yes","category_id":"1"}]""",
            """[$first,{"id":"other","label":"乙","value":"yes","category_id":1.5}]""",
            """[$first,{"id":"other","label":"乙","value":true}]""",
        ).forEach { raw -> assertThrows(IllegalArgumentException::class.java) { read(raw) } }
    }
}
