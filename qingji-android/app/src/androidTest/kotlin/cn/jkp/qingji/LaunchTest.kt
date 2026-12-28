package cn.jkp.qingji

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LaunchTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun navigationAndRecreateKeepSelectedPage() {
        compose.onNodeWithContentDescription("新建").assertIsDisplayed()
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true).assertIsDisplayed()
        compose.onNodeWithText("对话").performClick()
        compose.onNodeWithContentDescription("选择对话").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithContentDescription("选择对话").assertIsDisplayed()
        compose.onNodeWithText("待办").performClick()
        compose.onNodeWithContentDescription("新建").assertIsDisplayed()
    }
}
