package cn.jkp.qingji.ui.chat

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

class ProposalLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun taskFieldsKeepTheirPositionsAfterConfirmation() {
        val task = SessionProposal(id = 7, conversationId = "00000000-0000-4000-8000-000000000001", requestId = "demo", tool = "propose_task",
            targetType = "task", status = "placed", batchId = "test", createTime = 1, updateTime = 1,
            payload = """{"after":{"title":"打印报告","startDate":"2026-12-14","startTime":"09:00","startReminder":true}}""")
        val history = SessionInteraction(conversationId = "00000000-0000-4000-8000-000000000001", messageId = 2, blockId = "p0",
            type = "proposal", blocking = true, decisionStatus = "confirmed", executionStatus = "succeeded",
            definition = "{}", createdTime = 1, updatedTime = 1)
        val saved = mutableStateOf(false)
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        if (!saved.value) ProposalCard(listOf(task), false, edit = { _, _ -> }) {
                            assertEquals(setOf(7L), it)
                            saved.value = true
                        } else ProposalSurface(listOf(ProposalItem(7, describe(task), task.tool, task.targetType)), history)
                    }
                }
            }
        }
        // 2026-12-14 统一确认卡布局时日期与时刻间距收为两个空格，同步断言。
        val fields = listOf("打印报告", "2026-12-14  09:00", "已开启")
        // 可交互行会合并子节点。只比较文字本身的位置，避免把整行触控区域当成文本。
        fun bounds() = fields.map { compose.onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
        val initial = bounds()
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
        compose.onNodeWithText("新增待办").assertDoesNotExist()
        capture("pending")
        compose.onNodeWithText("确认添加").performClick()
        compose.onNodeWithText("已保存").assertExists()
        compose.onNodeWithText("编辑").assertDoesNotExist()
        compose.onNodeWithText("确认添加").assertDoesNotExist()
        assertEquals(initial, bounds())
        capture("saved")
    }

    private fun capture(state: String) {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(dir, "proposal-$state.png").outputStream().use {
            compose.onNodeWithTag("proposal-card").captureToImage().asAndroidBitmap()
                .compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
