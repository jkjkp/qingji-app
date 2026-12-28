package cn.jkp.qingji.ui.chat

import android.content.ClipboardManager
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.agent.structured.ParseResult
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** R10：复制表格、读屏描述与窄屏/大字体下的完整金额（T23、T24）。 */
class StructuredMessageOpsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun copyTablePutsOnlyVisibleTextOnClipboard() {
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    StructuredMessageView(
                        listOf(
                            ModelBlock.StaticTable(
                                listOf("分类", "支出", "占比"),
                                listOf(listOf("餐饮", "¥75.00", "75%"), listOf("交通", "¥25.00", "25%")),
                            ),
                        ),
                    )
                }
            }
        }
        compose.onNodeWithTag("structured-copy-table").assertExists().performClick()
        val clipboard = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(ClipboardManager::class.java)
        val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(text.contains("分类 | 支出 | 占比"))
        assertTrue(text.contains("餐饮 | ¥75.00 | 75%"))
        assertFalse(text.contains("{"))
        assertFalse(text.contains("categories"))
    }

    @Test fun chartHasReadableSemanticsAndAmounts() {
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    StructuredMessageView(
                        listOf(ModelBlock.Chart("categories", ChartStyle.Bar)),
                        catalog = CATALOG,
                    )
                }
            }
        }
        compose.onNodeWithContentDescription("图表", substring = true).assertExists()
        compose.onNodeWithContentDescription("¥75.00", substring = true).assertExists()
        compose.onNodeWithText("¥75.00  ·  75%").assertExists()
        compose.onNodeWithText("¥25.00  ·  25%").assertExists()
    }

    @Test fun narrowDarkAndDoubleFontKeepAmountsAndCopy() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                QingjiTheme(darkTheme = true) {
                    Surface(Modifier.width(320.dp).fillMaxSize()) {
                        StructuredMessageView(
                            listOf(ModelBlock.ViewTable("categories", listOf("name", "amount"))),
                            catalog = CATALOG,
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("¥75.00").assertExists()
        compose.onNodeWithText("¥25.00").assertExists()
        compose.onNodeWithTag("structured-copy-table").assertExists()
        capture("r10-ops-dark.png")
    }

    private fun capture(name: String) {
        val file = java.io.File(
            InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            name,
        )
        java.io.FileOutputStream(file).use {
            compose.onRoot().captureToImage().asAndroidBitmap()
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    /** 已保存的回答不再提供无实际动作的“重新生成”，避免点了没有反应。 */
    @Test fun storedStructuredAnswerHasNoRegenerateAction() {
        val actions = ChatActions(
            send = {}, confirm = { _, _ -> }, cancel = {}, respond = { _, _ -> }, edit = null,
            retry = {}, open = { _, _ -> },
        )
        val entry = ChatEntry(
            9, "assistant", null, null,
            listOf(ChatBlock.Structured("d9", listOf(ModelBlock.Heading(2, "标题")), null)),
            0,
        )
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { ChatMessageItem(entry, busy = false, blocked = false, actions = actions) }
            }
        }
        compose.onNodeWithText("标题").assertExists()
        compose.onNodeWithText("重新生成").assertDoesNotExist()
    }

    @Test fun semanticsCoverCopyAndChartForAccessibility() {
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    StructuredMessageView(
                        listOf(
                            ModelBlock.Chart("categories", ChartStyle.Bar),
                            ModelBlock.ViewTable("categories", listOf("name", "amount")),
                        ),
                        catalog = CATALOG,
                    )
                }
            }
        }
        val dump = compose.onRoot(useUnmergedTree = true).printToString()
        assertTrue(dump.contains("复制表格"))
        assertTrue(dump.contains("图表"))
        assertTrue(dump.contains("¥75.00"))
        val file = java.io.File(
            InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "r10-semantics.txt",
        )
        file.writeText(dump)
        capture("r10-ops.png")
    }

    private companion object {
        val CATALOG: RenderCatalog = (RenderCatalog.parse(
            """{"scope":"demo","views":{"categories":{"label":"分类支出","allows":["table","chart"],
            "styles":["bar"],"columns":["name","amount","share"],
            "labels":{"name":"分类","amount":"支出","share":"占比"},
            "formats":{"amount":"fen","share":"basis_points"},
            "rows":[["餐饮",7500,7500],["交通",2500,2500]]}}}""",
        ) as ParseResult.Valid<RenderCatalog>).value
    }
}
