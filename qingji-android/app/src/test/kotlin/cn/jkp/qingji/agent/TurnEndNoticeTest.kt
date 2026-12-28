package cn.jkp.qingji.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TurnEndNoticeTest {
    @Test fun visibleNeverNotifies() {
        assertNull(turnEndNotice("waiting_user", "已达到时间预算，是否继续？", visible = true))
        assertNull(turnEndNotice("terminal", null, visible = true))
    }

    @Test fun interactionParkNeverNotifies() {
        assertNull(turnEndNotice("waiting_user", null, visible = false))
    }

    @Test fun terminalNeverNotifies() {
        assertNull(turnEndNotice("terminal", null, visible = false))
        assertNull(turnEndNotice("terminal", "已停止", visible = false))
    }

    @Test fun suspendedTurnInBackgroundNotifies() {
        assertEquals("本轮已暂停，点此继续", turnEndNotice("waiting_user", "已处理 3 步，是否继续？", visible = false))
    }
}
