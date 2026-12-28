package cn.jkp.qingji

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.espresso.Espresso.pressBack
import cn.jkp.qingji.ui.tasks.TaskSample
import cn.jkp.qingji.ui.tasks.TasksScreen
import cn.jkp.qingji.ui.tasks.TasksState
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

class TaskMenuAnchorTest {
    @get:Rule val compose = createComposeRule()

    @Test fun lightRowHighlight() = checkRowHighlight(dark = false)

    @Test fun darkRowHighlight() = checkRowHighlight(dark = true)

    private fun checkRowHighlight(dark: Boolean) {
        val rows = listOf(TaskSample(1L, "开会", "今天", "17:00"), TaskSample(2L, "准备", "今天", ""))
        compose.setContent { QingjiTheme(dark) { TasksScreen(remember { TasksState(rows) }) } }
        val list = compose.onNodeWithTag("todoList")
        val origin = list.fetchSemanticsNode().boundsInRoot.topLeft
        fun center(item: SemanticsNodeInteraction) = item.fetchSemanticsNode().boundsInRoot.center - origin
        val circle = center(compose.onNodeWithContentDescription("完成：开会"))
        val y = circle.y.toInt()
        val next = center(compose.onNodeWithText("准备")).y.toInt()
        val before = list.captureToImage().toPixelMap()
        compose.onNodeWithText("开会").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("编辑：开会").assertIsDisplayed()
        val during = list.captureToImage().toPixelMap()
        val tint = during[3, y]
        assertNotEquals(before[3, y], tint)
        assertEquals(tint, during[circle.x.toInt(), y])
        assertEquals(tint, during[during.width / 2, y])
        assertEquals(tint, during[during.width - 4, y])
        assertEquals(before[3, next], during[3, next])
        pressBack()
        assertEquals(before[3, y], list.captureToImage().toPixelMap()[3, y])
    }

    @Test fun menuUsesPressPointAndFlipsAtEdges() {
        val rows = (1L..40L).map { TaskSample(it, "任务$it", "今天", "") }
        compose.setContent { QingjiTheme { TasksScreen(remember { TasksState(rows) }) } }
        checkAnchor("任务1", right = false, bottom = false)
        checkAnchor("任务1", right = true, bottom = false)
        compose.onNodeWithTag("todoList").performScrollToNode(hasText("任务40"))
        checkAnchor("任务39", right = true, bottom = true)
        // 最底一行可能触发菜单的安全边距，检查两个操作均可见。
        compose.onNodeWithText("任务40").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("编辑：任务40").assertIsDisplayed()
        compose.onNodeWithContentDescription("删除：任务40").assertIsDisplayed()
        pressBack()
    }

    private fun checkAnchor(title: String, right: Boolean, bottom: Boolean) {
        val row = compose.onNodeWithText(title)
        val node = row.fetchSemanticsNode()
        val point = Offset(node.size.width * (if (right) .95f else .12f), node.size.height * .35f)
        // 菜单与列表属于两个窗口，统一到屏幕坐标再比较。
        val root = compose.onRoot().fetchSemanticsNode()
        val touch = compose.runOnIdle { root.layoutInfo.coordinates.localToScreen(node.boundsInRoot.topLeft + point) }
        row.performTouchInput { longClick(point) }
        val popup = compose.onNode(isPopup()).assertIsDisplayed().fetchSemanticsNode()
        val corner = compose.runOnIdle {
            popup.layoutInfo.coordinates.localToScreen(
                Offset(if (right) popup.size.width.toFloat() else 0f, if (bottom) popup.size.height.toFloat() else 0f)
            )
        }
        compose.onNodeWithContentDescription("编辑：$title").assertIsDisplayed()
        assertEquals(touch.x, corner.x, 2f)
        assertEquals(touch.y, corner.y, 2f)
        pressBack()
    }
}
