package cn.jkp.qingji.agent.loop

import org.junit.Assert.*
import org.junit.Test

class V2AuthorizationTest: V2ActionFixture() {
    private fun wrong(text: String) = scenario {
        strict = false
        val id = timed()
        reject(text,call("complete_task","id" to id))
        assertNull(tasks.findActive(id)!!.completedTime)
    }

    @Test fun readCannotComplete() = wrong("搜索明天的待办")
    @Test fun searchByStateCannotChangeState() = wrong("查一下已完成的待办")
    @Test fun suggestionCannotComplete() = wrong("你看着来")
    @Test fun unrelatedCreationCannotComplete() = wrong("新增待办看牙")
    @Test fun sameOperationDifferentTarget() = wrong("标记还书已完成")
    @Test fun legacyRoundStillRequiresAuthority() = scenario {
        strict=false
        val id=timed()
        request("聊聊音乐",call("complete_task","id" to id),legacy=true)
        assertNull(tasks.findActive(id)!!.completedTime)
        pending("聊聊音乐",task("买票","explicit" to true),legacy=true)
        assertEquals(1,taskList().size)
    }
    @Test fun negativeInImperative() = wrong("别把取拍子标记为已完成")
    @Test fun titleIsOnlyPartOfTarget() = scenario {
        val short=timed()
        tasks.create("去 YONEX 取拍子","店里")
        reject("标记去 YONEX 取拍子已完成",call("complete_task","id" to short))
        assertTrue(taskList().all { it.completedTime==null })
    }
    @Test fun explicitNegative() = wrong("不要把取拍子标记已完成")
    @Test fun fabricatedAmountMustWait() = scenario {
        strict = false
        ledger.addCategory("餐饮")
        pending("午饭花了18元",entry("180","explicit" to true))
        assertTrue(entries().isEmpty())
    }

    @Test fun duplicateTitlesCannotBeCompletedByGuessingAnId() = scenario {
        val id=timed()
        tasks.create("取拍子","另一条")
        reject("标记取拍子已完成",call("complete_task","id" to id))
        assertTrue(taskList().all { it.completedTime==null })
    }

    @Test fun hypotheticalCompletionRequiresExplicitIntent() = wrong("如果取拍子已完成就去吃饭")

    @Test fun budgetCannotBecomeAnAutomaticExpense() = scenario {
        strict=false
        ledger.addCategory("餐饮")
        pending("午饭预算18元",entry("18","explicit" to true))
        pending("午饭花了18元",entry("18","title" to "晚餐","explicit" to true))
        assertTrue(entries().isEmpty())
    }

    @Test fun ambiguousNewTitleMustWait() = scenario {
        strict = false
        pending("添加待办还书",task("取快递","explicit" to true))
        assertTrue(taskList().isEmpty())
    }

    @Test fun taskOnlyPromptHasNoUnrelatedCategories() = scenario {
        val turn=turns.start("明天取件","test","url","{}")
        val defs=MissedWrite("propose_task","待办").definitions(tools.definitions())
        val prompt=TurnPrompt.compose(turn,defs,listOf("隐私类别"),"")
        assertTrue(prompt.contains("最早"))
        assertFalse(prompt.contains("隐私类别"))
    }
}
