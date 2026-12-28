package cn.jkp.qingji.reminder

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderSyncTest {
    @Test fun retryReadsCurrentDataAndStopsAfterTwoAttempts() = kotlinx.coroutines.runBlocking {
        val attempts = mutableListOf<Boolean>()
        var failures = 0
        assertTrue(syncObservedAlerts({ fresh ->
            attempts.add(fresh)
            if (!fresh) throw IllegalStateException("第一次失败")
            true
        }, { failures++ }))
        assertTrue(attempts == listOf(false, true) && failures == 1)
        attempts.clear()
        assertFalse(syncObservedAlerts({ fresh -> attempts.add(fresh); false }, { throw it }))
        assertTrue(attempts == listOf(false, true))
        attempts.clear()
        assertTrue(syncObservedAlerts({ fresh -> attempts.add(fresh); true }, { throw it }))
        assertTrue(attempts == listOf(false))
    }

    @Test
    fun treatsEarlyDeliveryWithinGraceAsDue() {
        assertTrue(isAlertDue(fire = 1_000L, now = 1_000L))
        assertTrue(isAlertDue(fire = 1_000L, now = 900L))
        assertTrue(isAlertDue(fire = 1_000L, now = 1_000L - FIRE_GRACE_MS))
        assertFalse(isAlertDue(fire = 1_000L, now = 1_000L - FIRE_GRACE_MS - 1))
        assertTrue(isAlertDue(fire = 1_000L, now = 5_000L))
    }

    @Test
    fun skipsStoreWriteWhenSetFailureAndChangesStaySame() {
        val set = setOf("1/开始/once/100")
        assertTrue(isReminderStoreUnchanged(set, set, failed = false, previousFailed = false, changes = emptyMap()))
        assertFalse(isReminderStoreUnchanged(set, emptySet(), failed = false, previousFailed = false, changes = emptyMap()))
        assertFalse(isReminderStoreUnchanged(set, set, failed = true, previousFailed = false, changes = emptyMap()))
        assertTrue(isReminderStoreUnchanged(set, set, failed = true, previousFailed = true, changes = emptyMap()))
        assertFalse(
            isReminderStoreUnchanged(set, set, failed = false, previousFailed = false,
                changes = mapOf("1/开始/once/100" to -1L)),
        )
    }
}
