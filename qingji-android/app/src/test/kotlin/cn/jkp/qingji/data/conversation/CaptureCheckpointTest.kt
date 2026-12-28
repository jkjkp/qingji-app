package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CaptureCheckpointTest {
    @Test fun onlyPositiveCaptureIdsIdentifyQueueEntries() {
        val turn = SessionTurn(
            conversationId = "test", status = "waiting_user", model = "test", endpoint = "",
            createTime = 1, updateTime = 1, lastError = "offline",
        )
        assertNull(turn.captureId)
        for (id in listOf(-1, 0, 42)) {
            val queued = turn.copy(params = """{"capture":$id}""")
            assertEquals(if (id > 0) id.toLong() else null, queued.captureId)
            assertEquals(queued.captureId, queued.deferredCaptureId)
            assertNull(queued.copy(lastError = null).deferredCaptureId)
            assertNull(queued.copy(roundCount = 1).deferredCaptureId)
        }
    }

    @Test fun pauseWithErrorKeepsQueueButConfirmationMarksParsed() {
        assertNull(captureStatusAfterCheckpoint("waiting_user", false, "offline", false))
        assertNull(captureStatusAfterCheckpoint("running", false, null, false))
        assertEquals("parsed", captureStatusAfterCheckpoint("waiting_user", false, null, false))
        assertEquals("parsed", captureStatusAfterCheckpoint("running", true, null, false))
    }

    @Test fun terminalAndAbortedTurnsRecordQueueOutcome() {
        assertEquals("parsed", captureStatusAfterCheckpoint("terminal", false, null, false))
        assertEquals("failed", captureStatusAfterCheckpoint("terminal", false, "stopped", true))
        assertEquals("failed", captureStatusAfterCheckpoint("waiting_user", true, "stopped", true))
    }
}
