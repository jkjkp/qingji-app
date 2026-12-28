package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.conversation.session.SessionIndexEntity
import cn.jkp.qingji.data.conversation.ConversationRow
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** 对话历史页：分组、搜索、当前标识、重命名与删除确认。 */
class ConversationHistoryScreenTest {
    @get:Rule val compose = createComposeRule()
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)

    private fun at(date: LocalDate, time: LocalTime = LocalTime.of(9, 0)) =
        date.atTime(time).atZone(zone).toInstant().toEpochMilli()

    private fun row(id: Long, title: String, preview: String?, time: Long) = ConversationRow(
        SessionIndexEntity(id = id.toString(), title = title, lastActiveTime = time, createTime = time, updateTime = time),
        preview,
    )

    private val rows = listOf(
        row(1, "本月支出怎么省", "餐饮花了多少", at(today, LocalTime.now(zone).withNano(0))),
        row(2, "快速排序示例", "写一个快排", at(today.minusDays(1))),
        row(3, "出差报销整理", "上周的发票", at(today.minusDays(10))),
    )

    private fun open(
        data: List<ConversationRow> = rows,
        busy: Boolean = false,
        onNew: () -> Unit = {},
        onSelect: (String) -> Unit = {},
        onRename: (String, String) -> Unit = { _, _ -> },
        onDelete: (String) -> Unit = {},
    ) {
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    ConversationHistoryScreen(
                        rows = data, current = "1", busy = busy,
                        onSelect = onSelect, onNew = onNew, onRename = onRename, onDelete = onDelete, onClose = {},
                    )
                }
            }
        }
    }

    @Test fun newChatIconStartsConversation() {
        var clicks = 0
        open(onNew = { clicks++ })
        compose.onNodeWithText("新建").assertDoesNotExist()
        compose.onNodeWithContentDescription("新对话").assertIsDisplayed()
            .assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp).performClick()
        assertEquals(1, clicks)
    }

    @Test fun newChatIconIsDisabledWhileBusy() {
        open(busy = true)
        compose.onNodeWithContentDescription("新对话").assertIsDisplayed().assertIsNotEnabled()
    }

    @Test fun groupsRowsByDayAndSearchNarrowsTitles() {
        open()
        compose.onNodeWithTag("history-group-TODAY").assertIsDisplayed()
        compose.onNodeWithTag("history-group-YESTERDAY").assertIsDisplayed()
        compose.onNodeWithTag("history-group-EARLIER").assertIsDisplayed()
        compose.onNodeWithTag("history-search").performTextInput("快速")
        compose.onNodeWithText("快速排序示例").assertIsDisplayed()
        compose.onNodeWithText("本月支出怎么省").assertDoesNotExist()
        compose.onNodeWithText("没有找到相关对话").assertDoesNotExist()
    }

    @Test fun selectingRowSwitchesConversation() {
        var selected = ""
        open(onSelect = { selected = it })
        compose.onNodeWithTag("history-row-2").performClick()
        assertEquals("2", selected)
    }

    @Test fun renameAndDeleteAskThenReport() {
        var renamed: Pair<String, String>? = null
        var deleted = ""
        open(onRename = { id, title -> renamed = id to title }, onDelete = { deleted = it })

        compose.onNodeWithContentDescription("更多操作，本月支出怎么省").performClick()
        compose.onNodeWithText("重命名").performClick()
        compose.onNodeWithTag("history-rename-field").performTextClearance()
        compose.onNodeWithTag("history-rename-field").performTextInput("十二月支出")
        compose.onNodeWithText("保存").performClick()
        assertEquals("1" to "十二月支出", renamed)

        compose.onNodeWithContentDescription("更多操作，本月支出怎么省").performClick()
        compose.onNodeWithText("删除").performClick()
        compose.onNodeWithContentDescription("确认删除").performClick()
        assertEquals("1", deleted)
    }

    @Test fun emptyAndNoResultStates() {
        open(data = emptyList())
        compose.onNodeWithText("还没有对话").assertIsDisplayed()
        compose.onNodeWithText("点新建开始一次对话").assertIsDisplayed()
    }

    @Test fun searchWithoutMatchShowsClearAction() {
        open()
        compose.onNodeWithTag("history-search").performTextInput("没有这条")
        compose.onNodeWithText("没有找到相关对话").assertIsDisplayed()
        compose.onNodeWithText("清除搜索").performClick()
        compose.onNodeWithText("本月支出怎么省").assertIsDisplayed()
    }
}
