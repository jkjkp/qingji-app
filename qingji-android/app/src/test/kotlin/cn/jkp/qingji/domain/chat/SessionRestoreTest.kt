package cn.jkp.qingji.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** 进入对话页时的默认会话：优先上次打开，其次最近活跃，都没有则新会话。 */
class SessionRestoreTest {
    @Test fun storedSessionWinsEvenIfItIsOlder() {
        assertEquals("2", restoreSession("2", listOf("5", "2", "1")))
    }

    @Test fun deletedSessionFallsBackToNewestActive() {
        assertEquals("5", restoreSession("9", listOf("5", "2")))
    }

    @Test fun nothingStoredUsesNewestActive() {
        assertEquals("5", restoreSession(null, listOf("5", "2")))
    }

    @Test fun noSessionsStartsNewChat() {
        assertEquals("", restoreSession("3", emptyList()))
    }
}
