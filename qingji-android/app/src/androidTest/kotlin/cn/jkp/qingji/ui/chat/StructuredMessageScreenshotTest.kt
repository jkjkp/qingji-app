package cn.jkp.qingji.ui.chat

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.agent.structured.MessagePart
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.agent.structured.ParseResult
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.agent.structured.TextStyle
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * 仅显式传入 r4Shots=true 时运行，用于浅深主题截图对照。
 * 图片写到应用私有 cache，采集后清理，不进仓库。
 */
class StructuredMessageScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun light() = shoot("r4-light.png", dark = false)

    @Test fun dark() = shoot("r4-dark.png", dark = true)

    /** R5 数据组件的浅色核对图，与 R4 分开保存。 */
    @Test fun data() = shootData("r5-data.png", dark = false)

    private fun shootData(name: String, dark: Boolean) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("r4Shots") == "true")
        val catalog = RenderCatalog.parse(DATA_CATALOG) as ParseResult.Valid<RenderCatalog>
        compose.setContent {
            QingjiTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        StructuredMessageView(DATA_BLOCKS, catalog = catalog.value)
                    }
                }
            }
        }
        compose.waitForIdle()
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, name)
        FileOutputStream(file).use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun shoot(name: String, dark: Boolean) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("r4Shots") == "true")
        compose.setContent {
            QingjiTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        StructuredMessageView(BLOCKS, valueText = { "本月支出 100 元。" })
                    }
                }
            }
        }
        compose.waitForIdle()
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, name)
        FileOutputStream(file).use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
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
            ModelBlock.Quote(listOf(MessagePart.Text("先做重要的事"))),
            ModelBlock.Divider,
            ModelBlock.StaticTable(
                headers = listOf("项目", "说明"),
                rows = listOf(listOf("甲", "第一项"), listOf("乙", "第二项")),
            ),
        )

        val DATA_BLOCKS = listOf(
            ModelBlock.Heading(2, "本月消费"),
            ModelBlock.Metric("total"),
            ModelBlock.ViewTable("categories", listOf("name", "amount", "share")),
            ModelBlock.Chart("categories", ChartStyle.Bar),
            ModelBlock.Chart("categories", ChartStyle.Pie),
        )

        const val DATA_CATALOG = """{"scope":"demo","views":{
            "total":{"label":"本月支出","allows":["metric"],"unit":"fen","value":10000},
            "categories":{"label":"分类支出","allows":["table","chart"],"styles":["bar","pie"],
              "columns":["name","amount","share"],
              "labels":{"name":"分类","amount":"支出","share":"占比"},
              "formats":{"amount":"fen","share":"basis_points"},
              "rows":[["餐饮",7500,7500],["交通",2500,2500]]}}}"""
    }
}
