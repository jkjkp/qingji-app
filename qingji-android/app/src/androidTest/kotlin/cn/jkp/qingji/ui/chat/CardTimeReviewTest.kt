package cn.jkp.qingji.ui.chat

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.loop.ConversationLoopFixture
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.domain.interaction.proposalDisplay
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import cn.jkp.qingji.reminder.alertStore
import cn.jkp.qingji.reminder.defaultTime
import cn.jkp.qingji.ui.theme.QingjiTheme
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 不改设备设置。确认内容与可追溯快照必须可读，不把计划提醒描述成已送达。 */
class CardTimeReviewTest : ConversationLoopFixture() {
    @get:Rule val compose = createComposeRule()
    private val day = "2026-12-27"
    private val later = "2026-12-28"
    private fun JSONObject.review(before: JSONObject? = null) = proposalDisplay(
        JSONObject().put("before", before).put("after", this).toString(),
        if (before == null) "propose_task" else "propose_edit", "task")

    private fun show(row: SessionProposal) {
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                ProposalCard(listOf(row), busy = false, reference = { _, _ -> }) { error("不能自动确认") }
            }
        }
    }

    @Test fun crossMidnightTimesAndMergedStrengthSurviveReviewSnapshot() = scenario {
        val plan = ReminderPlan(listOf(ReminderSpec("start", -20),
            ReminderSpec("fixed", at = "2026-12-27T23:50", strength = "strong"),
            ReminderSpec("due", -15, strength = "important")), 30, 4)
        val t = posted(input("拿拍子，开始前二十分钟和截止前十五分钟提醒，另加夜间强提醒。"),
            task("拿拍子", "startDate" to later, "startTime" to "00:10", "dueDate" to later,
                "dueTime" to "19:00", "reminderPlan" to JSONObject(plan.encode())))
        val row = rows(t).single()
        show(row)
        val field = hasTestTag("draft-field-reminderPlan")
        compose.onNode(field and hasText("2026-12-28 18:45", substring = true)).assertHasClickAction()
        val expected = describe(row)
        for (token in listOf("开始前 20 分钟", "截止前 15 分钟", "同刻合并", "强提醒", "重要",
            "2026-12-28 18:45", "最多 4 次")) assertTrue(expected, token in expected)
        assertEquals(2, expected.split("2026-12-27 23:50").size)
        db.sessions.store.trimCache()
        assertEquals(expected, proposalItems(card(t)).single().summary)
        assertEquals(row, rows(t).single())
        assertTrue(taskList().isEmpty())
    }

    @Test fun changingOnlyTheStartAlsoShowsOldAndNewReminderInstants() {
        val plan = ReminderPlan(listOf(ReminderSpec("start", -20)))
        val old = JSONObject().put("title", "拿拍子").put("startDate", day)
            .put("startTime", "15:00").put("reminderPlan", plan.encode())
        val next = JSONObject(old.toString()).put("startTime", "16:00")
        val text = next.review(old).fields.single { it.key == "reminderPlan" }.text
        assertTrue(text, "2026-12-27 14:40" in text.substringBefore(" → "))
        assertTrue(text, "2026-12-27 15:40" in text.substringAfter(" → "))
    }

    @Test fun dateOnlyUsesTheConfiguredTimeOnlyWhenKnown() = scenario {
        val plan = ReminderPlan(listOf(ReminderSpec("due", -15)))
        val t = posted(input("明天交材料，截止前十五分钟提醒。"),
            task("交材料", "dueDate" to day, "reminderPlan" to JSONObject(plan.encode())))
        val row = rows(t).single()
        val summary = describe(row)
        assertTrue(summary, "截止前 15 分钟" in summary)
        assertFalse(summary, "08:45" in summary)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fallback = LocalTime.parse(context.alertStore.data.first()[defaultTime] ?: "09:00")
        val expected = LocalDate.parse(day).atTime(fallback).minusMinutes(15).toString().replace('T', ' ')
        show(row)
        val field = hasTestTag("draft-field-reminderPlan") and hasText(expected, substring = true)
        compose.waitUntil(5_000) { compose.onAllNodes(field).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(field).assertHasClickAction()
        assertTrue(taskList().isEmpty())
    }

    @Test fun booleanOnlyReminderUsesConfiguredTimeAndKeepsItsOwnReference() = scenario {
        val t = posted(input("明天交材料，到期提醒。"),
            task("交材料", "dueDate" to day, "dueReminder" to true))
        val row = rows(t).single()
        assertFalse(fields(t).has("reminderPlan"))
        assertFalse(describe(row).contains("09:00"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fallback = LocalTime.parse(context.alertStore.data.first()[defaultTime] ?: "09:00")
        val expected = day + " " + fallback
        show(row)
        val stamp = hasAnyAncestor(hasTestTag("proposal-card")) and hasText(expected, substring = true)
        compose.waitUntil(5_000) { compose.onAllNodes(stamp).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("draft-field-dueReminder").assertHasClickAction()
        val active = fields(t).put("dueTime", "10:17")
        fun summary() = describe(row.copy(payload = JSONObject(row.payload).put("after", active).toString()))
        assertTrue(summary(), "强提醒" in summary())
        active.put("dueReminder", false)
        assertFalse(summary(), "强提醒" in summary())
        active.put("dueReminder", true).put("repeatRule", "DAILY|2026-12-28||11:00||")
        assertFalse(summary(), "2026-12-27 10:17" in summary())
        assertEquals(row, rows(t).single())
    }

    @Test fun repeatingRulesAreReadableAndDoNotInventOneOccurrence() {
        val plan = ReminderPlan(listOf(ReminderSpec("due", -15)))
        val data = JSONObject().put("title", "训练").put("reminderPlan", plan.encode())
            .put("repeatRule", "WEEKLY|2026-12-28|1,3|15:00,17:00|2027-03-01|")
        val display = data.review()
        for (token in listOf("每周", "一", "三", "15:00", "17:00", later, "2027-03-01", "截止前 15 分钟"))
            assertTrue(display.summary, token in display.summary)
        assertFalse(display.summary, "|" in display.summary || "14:45" in display.summary)
        val quota = JSONObject(data.toString()).put("repeatRule", "MONTHLY|2026-12-28||||5")
        val changed = quota.review(data).fields.single { it.key == "repeatRule" }.text
        assertTrue(changed, "每周" in changed.substringBefore(" → "))
        assertTrue(changed, "每月 5 次" in changed.substringAfter(" → "))
        assertFalse(changed, "|" in changed)
    }
}
