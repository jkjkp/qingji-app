package cn.jkp.qingji.ui.chat

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.junit4.v2.createComposeRule
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.ui.theme.QingjiTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ProposalQuickEditTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compactEntryKeepsReferenceAndQuickEditWithoutPencilButtons() {
        val row = SessionProposal(id = 7, conversationId = "fixture", turnId = 42, requestId = "test",
            tool = "propose_entry", targetType = "entry", status = "placed", batchId = "draft",
            createTime = 1, updateTime = 1, payload = """{"draftProtocol":3,"after":{"title":"GPT订阅",
            "type":"expense","category":"其他","currency":"USD","originalAmount":"68.8","amount":"458.50",
            "fxProvider":"Frankfurter","exchangeRate":"6.6643","rateDate":"2026-12-31",
            "quoteDay":"2026-12-31","fetchedAt":1,"timestamp":1798684740000}}""")
        val references = mutableListOf<String>()
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                ProposalCard(listOf(row), busy = false, edit = { _, _ -> error("不应直接保存") },
                    reference = { _, key -> references.add(key) }) { error("不应确认") }
            }
        }
        compose.onNodeWithText("编辑").assertIsDisplayed()
        compose.onAllNodes(hasContentDescription("编辑",substring = true),useUnmergedTree = true)
            .assertCountEquals(0)
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        dir.resolve("proposal-fx-compact.png").outputStream().use {
            compose.onNodeWithTag("proposal-card").captureToImage().asAndroidBitmap()
                .compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val title = compose.onNodeWithTag("draft-field-title")
        title.performClick()
        title.performTouchInput { longClick() }
        compose.onNodeWithText("编辑标题").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("title"),references) }
    }

    @Test fun missingRateBlocksConfirmationAndOffersLocalDateAndDebitEdits() {
        val row = SessionProposal(id = 7, conversationId = "fixture", turnId = 42, requestId = "test",
            tool = "propose_entry", targetType = "entry", status = "placed", batchId = "draft",
            createTime = 1, updateTime = 1, payload = """{"draftProtocol":3,"after":{"title":"订阅",
            "type":"expense","category":"订阅","currency":"USD","originalAmount":"68.8","fxPending":true,
            "timestamp":1,"occurred":"2026-12-26T10:40"}}""")
        val edits = mutableListOf<Map<String,String>>()
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                ProposalCard(listOf(row),busy = false, edit = { changed, fields ->
                    assertEquals(row,changed)
                    edits.add(fields)
                }) { error("不能确认未换算的外币") }
            }
        }
        compose.onNodeWithText("确认记账").assertIsNotEnabled()
        compose.onNodeWithText("重试汇率").performClick()
        compose.onNodeWithTag("draft-field-occurred").performClick()
        compose.onNodeWithText("昨天").performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText("实际扣款").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("498")
        compose.onNodeWithText("保存修改").performClick()
        compose.runOnIdle {
            assertEquals(listOf(mapOf("retryRate" to "true"),
                mapOf("occurred" to LocalDate.now().minusDays(1).toString()+"T10:40"),
                mapOf("actualCny" to "498")),edits)
        }
    }
}
