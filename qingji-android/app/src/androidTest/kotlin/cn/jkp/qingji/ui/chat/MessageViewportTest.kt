package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MessageViewportTest {
    @get:Rule val compose = createComposeRule()

    @Test fun floatingRightArrowJumpsToBottomAboveComposerInset() {
        compose.setContent {
            MessageViewport(
                list = rememberLazyListState(),
                hasMessages = true,
                modifier = Modifier.size(320.dp, 360.dp),
                bottomInset = 76.dp,
            ) {
                item { Spacer(Modifier.height(600.dp)) }
                item { Text("最新消息") }
            }
        }
        val list = compose.onNode(hasScrollAction())
        val arrow = compose.onNodeWithContentDescription("回到最新")
        val bounds = list.getUnclippedBoundsInRoot()
        val button = arrow.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(360f, (bounds.bottom - bounds.top).value, 1f)
        assertEquals(48f, (button.right - button.left).value, 1f)
        assertEquals(48f, (button.bottom - button.top).value, 1f)
        assertEquals(16f, (bounds.right - button.right).value, 1f)
        assertEquals(76f, (bounds.bottom - button.bottom).value, 1f)
        arrow.performClick()
        compose.onNodeWithText("最新消息").assertIsDisplayed()
        arrow.assertDoesNotExist()
        assertEquals(bounds, list.getUnclippedBoundsInRoot())
        list.performScrollToIndex(0)
        arrow.assertIsDisplayed()
    }
}
