package cn.jkp.qingji.ui.chat

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.loop.ConversationLoopFixture
import cn.jkp.qingji.ui.theme.QingjiTheme
import java.io.File
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 真实回合、消息映射及 Compose 组件。仅模型响应与导航接收器由测试提供。 */
class ConversationThreadScreenTest : ConversationLoopFixture() {
    @get:Rule val compose = createComposeRule()
    private val entriesState=mutableStateOf(emptyList<ChatEntry>())
    private var sent: String?=null
    private val actions=ChatActions(
        send={ sent=it }, confirm={ _,_->error("不能自动确认") }, cancel={ error("未取消") },
        respond={ _,_-> error("没有点选") }, edit=null, retry={}, open={ _,_-> },
    )
    private suspend fun reload(cid: String) {
        db.sessions.store.trimCache()
        val history=turns.messages(cid).first()
        val cards=interactions.observeConversation(cid).first()
        val live=cards.mapNotNull { card -> card.batchId?.let { it to writes.byBatch(cid,it) } }.toMap()
        val mapped=MappedChat(cid,emptyList()).update(history,cards,live).entries
        compose.runOnIdle { entriesState.value=mapped }
        compose.waitForIdle()
    }
    private fun screen() {
        compose.setContent {
            var text by remember { mutableStateOf("") }
            QingjiTheme(darkTheme=false) {
                Surface(Modifier.fillMaxSize().testTag("conversation")) {
                    Column {
                        ChatTopBar("取拍子和晚饭提醒",false,rememberLazyListState(),{}, {})
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                            verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            entriesState.value.forEach { entry ->
                                key(entry.id) { ChatMessageItem(entry,false,false,actions,entry.user && entry.id>1) }
                            }
                        }
                        ChatComposer({text},{text=it},false,true,false,{actions.composeMessage(it);text=""},{},
                            modifier=Modifier.padding(12.dp))
                    }
                }
            }
        }
    }
    private fun proof(name: String) {
        compose.onAllNodesWithText("草稿",substring=true).assertCountEquals(0)
        val bitmap=compose.onNodeWithTag("conversation").captureToImage().asAndroidBitmap()
        val dir=InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(dir,"draft-thread-$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
    }

    @Test fun questionSurvivesAnotherTopicAndHandwrittenAnswerReopensJustThatSubject() = scenario {
        val question="晚饭时想几点收到提醒？"
        val ask=call("ask_user","question" to question,"options" to JSONArray(listOf("18:00","18:30","19:00")))
        val first=respond(input("明天去拿拍子，下午三点后，晚饭时间提醒。"),calls(ask))
        val cid=first.conversationId
        val original=card(first)
        screen()
        reload(cid)
        val anchor=hasText(question) and hasAnyAncestor(hasTestTag("chat-assistant-${original.messageId}"))
        compose.onNode(anchor).assertIsDisplayed()
        val next=input("顺便看看今天花了多少钱。",cid)
        val today="2026-12-26"
        val answer="今天还没有支出记录。"
        respond(next,calls(call("query_ledger","start" to today,"end" to today)),say(answer))
        reload(cid)
        compose.onNode(anchor).assertIsDisplayed()
        compose.onNodeWithText(answer).assertIsDisplayed()
        assertTrue(compose.onNode(anchor).fetchSemanticsNode().boundsInRoot.bottom <
            compose.onNodeWithText(answer).fetchSemanticsNode().boundsInRoot.top)
        assertEquals(original,card(first))
        proof("switched")
        val raw="  拿拍子那件事，\n六点半提醒。  "
        compose.onNode(hasSetTextAction()).performTextInput(raw)
        compose.onNodeWithContentDescription("发送").performClick()
        compose.waitForIdle()
        assertEquals(raw,sent)
        val nextInput=input(requireNotNull(sent),cid)
        val alert=JSONObject().put("items",JSONArray().put(JSONObject().put("anchor","fixed").put("at","2026-12-27T18:30")))
        posted(nextInput,task("拿拍子","startDate" to "2026-12-27","startTime" to "15:00",
            "reminderPlan" to alert,"responseTo" to link(original),"question" to "按这个时间提醒你吗？"))
        reload(cid)
        compose.onNode(anchor).assertExists()
        compose.onNodeWithText("确认添加").performScrollTo().assertIsDisplayed()
        compose.onNode(hasText("15:00",substring=true) and hasAnyAncestor(hasTestTag("proposal-card"))).assertExists()
        compose.onNode(hasText("18:30",substring=true) and hasAnyAncestor(hasTestTag("proposal-card"))).assertExists()
        compose.onNode(hasText("截止",substring=true) and hasAnyAncestor(hasTestTag("proposal-card"))).assertDoesNotExist()
        assertTrue(taskList().isEmpty())
        assertEquals(original.messageId,card(first).messageId)
        proof("answered")
    }
}
