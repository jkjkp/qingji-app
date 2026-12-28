package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import cn.jkp.qingji.agent.structured.DisplayBlock
import cn.jkp.qingji.agent.structured.DisplayMessage
import cn.jkp.qingji.agent.structured.MessagePart
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.agent.structured.RenderErrorCode
import cn.jkp.qingji.agent.structured.RenderOutcome
import cn.jkp.qingji.agent.structured.TextStyle
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** R7：生成中、终稿、停止与失败重试共用同一套展示（T15、T16）。 */
class StructuredAnswerPanelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun t15WaitingThenReadyShowsValidatedBlocksOnce() {
        var state by mutableStateOf<StructuredAnswerState>(StructuredAnswerState.Waiting)
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { StructuredAnswerPanel(state) }
            }
        }
        compose.onNodeWithTag("structured-waiting").assertExists()
        compose.onAllNodesWithText("version", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("blocks", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("render_message", substring = true).assertCountEquals(0)

        state = StructuredAnswerState.Ready(READY)
        compose.onNodeWithTag("structured-waiting").assertDoesNotExist()
        compose.onNodeWithText("本月消费").assertExists()
        compose.onNodeWithText("餐饮占比最高，其次交通。").assertExists()
        compose.onAllNodesWithText("本月消费").assertCountEquals(1)

        // 同一份稳定内容再次组合时不重复追加，也不退回原始 JSON。
        state = StructuredAnswerState.Ready(READY)
        compose.onAllNodesWithText("本月消费").assertCountEquals(1)
        compose.onAllNodesWithText("{", substring = true).assertCountEquals(0)
    }

    @Test fun t15LongAnswerScrollsAndStopKeepsPosition() {
        var state by mutableStateOf<StructuredAnswerState>(StructuredAnswerState.Ready(LONG))
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        StructuredAnswerPanel(state)
                    }
                }
            }
        }
        compose.onNodeWithText("第 20 项").performScrollTo().assertIsDisplayed()
        state = StructuredAnswerState.Stopped(LONG)
        compose.onNodeWithText("已停止生成").assertExists()
        // 停止只追加状态说明，不把已经读到的内容跳回顶部。
        compose.onNodeWithText("第 20 项").assertIsDisplayed()
    }

    @Test fun t16StopKeepsValidatedBlocksAndFailureRetriesOnce() {
        var state by mutableStateOf<StructuredAnswerState>(StructuredAnswerState.Ready(READY))
        var retried = 0
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    StructuredAnswerPanel(state, onRetry = { retried++ })
                }
            }
        }
        compose.onNodeWithText("本月消费").assertExists()

        // 停止只标记状态，已经通过校验的内容仍在原位置。
        state = StructuredAnswerState.Stopped(READY)
        compose.onNodeWithTag("structured-stopped").assertExists()
        compose.onNodeWithText("已停止生成").assertExists()
        compose.onNodeWithText("本月消费").assertExists()
        compose.onAllNodesWithText("本月消费").assertCountEquals(1)
        assertEquals(0, retried)

        state = StructuredAnswerState.Stopped(null)
        compose.onNodeWithText("已停止，未生成内容").assertExists()
        compose.onAllNodesWithText("本月消费").assertCountEquals(0)

        // 截断或超时映射为固定提示，重试只重建展示。
        state = RenderOutcome.Rejected(RenderErrorCode.INCOMPLETE, "细节不外显").toAnswerState()
        compose.onNodeWithTag("structured-failed").assertExists()
        compose.onNodeWithText("回答未完整生成，请重试").assertExists()
        compose.onAllNodesWithText("INCOMPLETE", substring = true).assertCountEquals(0)
        compose.onNodeWithText("重新生成回答").performClick()
        assertEquals(1, retried)

        state = RenderOutcome.Unavailable("网络不可用或连接中断").toAnswerState()
        compose.onNodeWithText("网络不可用或连接中断").assertExists()
        assertEquals(1, retried)
    }

    private companion object {
        val READY = DisplayMessage(
            listOf(
                DisplayBlock.Model(ModelBlock.Heading(2, "本月消费")),
                DisplayBlock.Model(
                    ModelBlock.Text(
                        TextStyle.Body,
                        listOf(
                            MessagePart.Text("餐饮占比"),
                            MessagePart.Text("最高", bold = true),
                            MessagePart.Text("，其次交通。"),
                        ),
                    ),
                ),
            ),
        )

        val LONG = DisplayMessage(
            listOf(
                DisplayBlock.Model(ModelBlock.Heading(2, "长回答")),
                DisplayBlock.Model(
                    ModelBlock.BulletList(
                        ordered = true,
                        items = (1..20).map { listOf(MessagePart.Text("第 $it 项")) },
                    ),
                ),
            ),
        )
    }
}
