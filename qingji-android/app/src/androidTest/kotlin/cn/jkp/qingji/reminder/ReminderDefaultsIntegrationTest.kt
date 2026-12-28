package cn.jkp.qingji.reminder

import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.conversation.BusinessRecords
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.settings.reminderDefaults
import cn.jkp.qingji.data.settings.setReminderDefaults
import cn.jkp.qingji.domain.interaction.taskReminders
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import cn.jkp.qingji.domain.time.TimeProvider
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReminderDefaultsIntegrationTest {
    @Test fun conversationUsesSameDefaultsAndPreservesReviewedAndExplicitChoices() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(ctx.packageName != "cn.jkp.qingji")
        val db = QingjiDatabase.getInstance(ctx)
        val records = BusinessRecords(db, TimeProvider { Instant.parse("2026-12-27T09:00:00Z").toEpochMilli() })
        val prior = ctx.reminderDefaults.first()
        val due = ReminderSpec("due", -30, strength = "important")
        val defaults = ReminderPlan(listOf(ReminderSpec("start", -10), due), 15, 2)
        fun point() = JSONObject().put("title", "会议").put("dueDate", "2030-01-05").put("dueTime", "16:00")
        suspend fun review(data: JSONObject): JSONObject {
            records.normalize("task", data, changed = data.keys().asSequence().toSet())
            return data
        }
        try {
            ctx.setReminderDefaults(defaults)
            val reviewed = review(point())
            val chosen = defaults.copy(items = listOf(due))
            assertEquals(chosen, reviewed.taskReminders())
            assertFalse(reviewed.getBoolean("dueReminder"))
            assertTrue(review(point().put("dueReminder", false)).taskReminders().items.isEmpty())
            val explicit = ReminderPlan(listOf(ReminderSpec("fixed", at = "2030-01-05T13:00")))
            assertEquals(explicit, review(point().put("reminderPlan", explicit.encode())).taskReminders())
            ctx.setReminderDefaults(ReminderPlan())
            assertTrue(review(point()).taskReminders().items.isEmpty())
            // 回合中更改设置不能悄悄改变用户刚审阅的内容。
            assertEquals(chosen.encode(), records.task(reviewed).reminderPlan)
        } finally {
            ctx.setReminderDefaults(prior)
        }
    }
}
