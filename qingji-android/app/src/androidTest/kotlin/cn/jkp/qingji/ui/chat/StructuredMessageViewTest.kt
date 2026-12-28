package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.agent.structured.MessagePart
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.agent.structured.TextStyle
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** R4：正文、代码、标题、列表、引用、分隔线与静态表格的展示（T06、T07）。 */
class StructuredMessageViewTest {
    @get:Rule val compose = createComposeRule()

    @Test fun t06TextCodeHeadingListQuoteAndDividerRender() {
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        StructuredMessageView(BLOCKS, valueText = { "本月支出 100 元。" })
                    }
                }
            }
        }

        compose.onNodeWithTag("structured-message").assertExists()
        compose.onNodeWithText("本月消费").assertIsDisplayed()
        compose.onNodeWithText("餐饮占比最高，其次交通。").assertIsDisplayed()
        compose.onNodeWithText("val a = 1\nval b = 2").assertTextEquals("val a = 1\nval b = 2")
        compose.onAllNodesWithText("•").assertCountEquals(2)
        compose.onNodeWithText("1.").assertIsDisplayed()
        compose.onNodeWithText("2.").assertIsDisplayed()
        compose.onNodeWithText("本月支出 100 元。").assertExists()
        compose.onNodeWithText("先做重要的事").assertExists()
        compose.onNodeWithTag("structured-divider").assertExists()
        assertEquals(1, compose.onAllNodesWithTag("structured-divider").fetchSemanticsNodes().size)
    }

    @Test fun t06LongListKeepsEveryItemReachable() {
        val blocks = listOf(
            ModelBlock.BulletList(false, (1..20).map { listOf(MessagePart.Text("第 $it 项")) }),
        )
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        StructuredMessageView(blocks)
                    }
                }
            }
        }
        compose.onNodeWithText("第 1 项").assertExists()
        compose.onNodeWithText("第 20 项").performScrollTo().assertIsDisplayed()
    }

    @Test fun t07SixColumnTableScrollsInsideNarrowMessage() {
        val headers = listOf("项目", "类型", "发生时间", "金额", "类别", "备注")
        val rows = listOf(
            listOf("早餐", "支出", "12 月 13 日 08:00", "¥5.00", "餐饮", "豆浆油条"),
            listOf("地铁", "支出", "12 月 13 日 09:10", "¥3.00", "交通", "通勤"),
        )
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.width(320.dp).fillMaxHeight()) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
                        StructuredMessageView(listOf(ModelBlock.StaticTable(headers, rows)))
                    }
                }
            }
        }
        compose.onNodeWithTag("structured-table").assertExists()
        compose.onNodeWithText("项目").assertIsDisplayed()
        compose.onNodeWithText("备注").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("豆浆油条").performScrollTo().assertIsDisplayed()
    }

    @Test fun t07LongChineseCellsWrapWithoutCrashing() {
        val headers = listOf("较长的中文字段名称", "说明", "另一个很长的列标题")
        val rows = listOf(listOf("这是一段很长的中文内容用来检查换行是否正常", "短", "尾部"))
        compose.setContent {
            QingjiTheme(darkTheme = true) {
                Surface(Modifier.width(320.dp).fillMaxHeight()) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
                        StructuredMessageView(listOf(ModelBlock.StaticTable(headers, rows)))
                    }
                }
            }
        }
        compose.onNodeWithText("这是一段很长的中文内容用来检查换行是否正常").assertExists()
        compose.onNodeWithText("另一个很长的列标题").performScrollTo().assertIsDisplayed()
    }

    private companion object {
        val BLOCKS = listOf(
            ModelBlock.Heading(2, "本月消费"),
            ModelBlock.Text(
                TextStyle.Body,
                listOf(
                    MessagePart.Text("餐饮占比"),
                    MessagePart.Text("最高", bold = true),
                    MessagePart.Text("，其次交通。"),
                ),
            ),
            ModelBlock.Text(TextStyle.Code, listOf(MessagePart.Text("val a = 1\nval b = 2"))),
            ModelBlock.BulletList(
                ordered = false,
                items = listOf(listOf(MessagePart.Text("早餐")), listOf(MessagePart.Text("午餐"))),
            ),
            ModelBlock.BulletList(
                ordered = true,
                items = listOf(listOf(MessagePart.Text("先看结论")), listOf(MessagePart.Value("summary"))),
            ),
            ModelBlock.Quote(listOf(MessagePart.Text("先做重要的事"))),
            ModelBlock.Divider,
            ModelBlock.StaticTable(
                headers = listOf("项目", "说明"),
                rows = listOf(listOf("甲", "第一项"), listOf("乙", "第二项")),
            ),
        )
    }
}
