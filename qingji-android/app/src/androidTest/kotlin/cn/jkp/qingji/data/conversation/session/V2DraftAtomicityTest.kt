package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.idea.IdeaRepository
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Test

class V2DraftAtomicityTest : V2FieldFixture() {
    @Test fun D031_blankRequiredTitleDoesNotApplyValidNote() = scenario {
        rejectAll(range(),"note" to "要带收据","title" to "  ")
    }

    @Test fun D032_invalidCalendarDayDoesNotChangeOtherBoundary() = scenario {
        rejectAll(range(),"dueTime" to "20:00","startDate" to "2026-02-29")
    }

    @Test fun D033_forbiddenSecondsLeaveMinutePrecisionIntact() = scenario {
        rejectAll(range(),"startTime" to "15:45","dueTime" to "19:00:30")
    }

    @Test fun D034_clearingDateWhileSupplyingClockIsContradictory() = scenario {
        rejectAll(range(),"title" to "取拍","dueDate" to "","dueTime" to "20:00")
    }

    @Test fun D035_invertedExplicitRangeDoesNotSilentlyChangeEitherSide() = scenario {
        rejectAll(range(),"startTime" to "20:00","dueTime" to "18:00")
    }

    @Test fun D036_invalidSwitchCannotTurnOffReminder() = scenario {
        rejectAll(range(),"startReminder" to "false","dueReminder" to "0")
    }

    @Test fun D037_repeatedWeekdayAndQuotaCannotBeCombined() = scenario {
        rejectAll(repeating(),"title" to "晨练","repeatRule" to "WEEKLY|2026-12-27|1,3|||3")
    }

    @Test fun D038_blankAmountCannotBeClearedWithOptionalFields() = scenario {
        rejectAll(entry(),"note" to "","amount" to "")
    }

    @Test fun D039_badAmountPrecisionCannotPartiallyRenameExpense() = scenario {
        rejectAll(entry(),"title" to "快车","amount" to "17.005")
    }

    @Test fun D040_tagIdInjectionCannotChangeIdeaOrReferences() = scenario {
        val ideas = IdeaRepository(db,clock)
        val original = ideas.addTag("已有")
        val card = place(start("整理备忘"),ToolCall("note","propose_idea",
            """{"content":"备忘","tags":"阅读"}"""))
        rejectAll(card,"content" to "改过的内容","tagIds" to "[$original]")
        assertEquals(listOf("已有"),ideas.observeTags().first().map { it.name })
    }
}
