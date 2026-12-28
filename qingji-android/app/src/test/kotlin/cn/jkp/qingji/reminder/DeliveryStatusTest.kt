package cn.jkp.qingji.reminder

import java.time.Instant
import java.time.ZoneOffset
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeliveryStatusTest {
    private val due = Instant.parse("2026-12-22T21:50:00Z").toEpochMilli()
    private val task = JSONObject("""{"dueDate":"2026-12-22","dueTime":"21:50","dueReminder":true}""")
    private val healthy = ReminderHealth(true,true,true,true,true,false)
    private fun status(
        key:String, health:ReminderHealth=healthy, time:Long=due-1, failed:Boolean=false,
    ) = deliveryReport(8,task,health,setOf(key),failed,"09:00",time,ZoneOffset.UTC).text

    @Test fun onlyCurrentIssuesOfferAnAction() {
        fun action(h: ReminderHealth=healthy, registered:Boolean=true, time:Long=due-1) =
            deliveryReport(8,task,h,if (registered) setOf("8/截止/once/$due") else emptySet(),
                false,"09:00",time,ZoneOffset.UTC).action
        assertTrue(action()==null)
        assertTrue(action(healthy.copy(notifications=false),false)==ReminderAction.Notify)
        assertTrue(action(healthy.copy(channel=false))==ReminderAction.Channel)
        assertTrue(action(healthy.copy(exact=false))==ReminderAction.Exact)
        assertTrue(action(registered=false)==ReminderAction.Retry)
        assertTrue(action(registered=false,time=due+1)==null)
    }

    @Test fun registrationMustMatchRecordEndpointAndInstant() {
        assertTrue(status("8/截止/once/$due").contains("已登记排期"))
        for (key in listOf("7/截止/once/$due","8/开始/once/$due","8/截止/once/${due-1}")) {
            assertFalse(status(key).contains("已登记排期"))
        }
        assertTrue(status("",failed=true).contains("调度异常"))
        assertTrue(status("8/截止/once/$due",time=due+1).contains("无法确认是否送达"))
    }

    @Test fun registeredDoesNotMeanDelivered() {
        val result = status("8/截止/once/$due",healthy.copy(channel=false,exact=false))
        assertTrue(result.contains("已登记排期"))
        assertTrue(result.contains("已关闭"))
        assertTrue(result.contains("可能延迟"))
        assertFalse(result.contains("已送达"))
    }

    @Test fun sameStartAndDueInstantMergesDeliveryCheck() {
        val same = JSONObject("""{"startDate":"2026-12-22","startTime":"21:50","dueDate":"2026-12-22","dueTime":"21:50","startReminder":true,"dueReminder":true}""")
        val report = deliveryReport(8, same, healthy, setOf("8/开始与截止/once/$due"), false, "09:00", due - 1, ZoneOffset.UTC)
        assertTrue(report.text.contains("开始与截止 21:50 已登记排期"))
        assertTrue(report.action == null)
    }
}
