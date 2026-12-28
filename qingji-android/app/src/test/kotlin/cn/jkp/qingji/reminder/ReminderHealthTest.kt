package cn.jkp.qingji.reminder

import org.junit.Assert.*
import org.junit.Test

class ReminderHealthTest {
    private val normal = ReminderHealth(true, true, true, true, false, false)

    @Test fun manualAndOptionalChecksNeverBlockDelivery() {
        assertEquals("权限正常", normal.summary)
        assertTrue(normal.copy(quiet = true, exact = false, fullScreen = false).canNotify)
        assertEquals(2, normal.copy(quiet = true, exact = false, fullScreen = false).missing)
        assertFalse(normal.copy(notifications = false).canNotify)
        assertFalse(normal.copy(channel = false).canNotify)
    }

    @Test fun channelAlertHasItsOwnDestination() {
        assertEquals(ReminderAlertAction.OPEN_CHANNEL,
            resolveReminderAlertBanner(false, true, true, false, channelEnabled = false)?.action)
        assertNull(resolveReminderAlertBanner(false, false, true, true, channelEnabled = false))
    }

    @Test fun marketingBrandHasPriorityAndUnknownValuesHaveAGuide() {
        assertEquals(DeviceBrand.HONOR, DeviceBrand.detect(" Honor ", "Huawei"))
        assertEquals(DeviceBrand.HUAWEI, DeviceBrand.detect("", "HUAWEI"))
        assertEquals(DeviceBrand.XIAOMI, DeviceBrand.detect("REDMI", ""))
        assertEquals(DeviceBrand.REALME, DeviceBrand.detect("Realme", "OPPO"))
        assertEquals(DeviceBrand.OPPO, DeviceBrand.detect("OnePlus", ""))
        assertEquals(DeviceBrand.VIVO, DeviceBrand.detect("iQOO", ""))
        assertEquals(DeviceBrand.OTHER, DeviceBrand.detect("unknown", "generic"))
    }

    @Test fun onlyCurrentPendingTrialCanFireOnce() {
        val trial = ReminderTrial("new", TEST_WAIT)
        assertFalse(trial.due("old", TEST_WAIT))
        assertFalse(trial.due("new", TEST_WAIT - FIRE_GRACE_MS - 1))
        assertTrue(trial.due("new", TEST_WAIT))
        assertFalse(trial.copy(fired = TEST_WAIT).due("new", TEST_WAIT + 1))
        assertTrue(trial.advice(TEST_WAIT + TEST_GRACE).contains("尚无触发"))
    }

    @Test fun submissionAloneDoesNotMeanReceived() {
        val sent = ReminderTrial("test", TEST_WAIT, TEST_WAIT, true)
        assertTrue(sent.advice(TEST_WAIT).contains("是否"))
        assertTrue(sent.copy(received = true).advice(TEST_WAIT).contains("通过"))
        assertTrue(sent.copy(received = false).advice(TEST_WAIT).contains("勿扰"))
        assertTrue(sent.copy(submitted = false).advice(TEST_WAIT).contains("未能提交"))
        assertTrue(sent.copy(fired = TEST_WAIT + TEST_GRACE + 1, received = true)
            .advice(TEST_WAIT).contains("延迟"))
    }
}
