package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.conversation.session.ChatSlice
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** G021–030 用真实列表、保存器、定位和滚动控制器测像素偏移。每次重建重新读合成窗口。 */
class V2ReadingAnchorTest {
    @get:Rule val compose = createComposeRule()
    private val restoration = StateRestorationTester(compose)
    private val cid = "00000000-0000-4000-8000-000000000097"
    private val partial = MutableStateFlow("")
    private val epoch = Any()
    private var first = 41L
    private var last = 100L
    private var header by mutableStateOf(false)
    private var inset by mutableStateOf(0.dp)
    private var expanded by mutableStateOf(false)
    private lateinit var holder: ChatStateHolder
    private lateinit var list: LazyListState
    private lateinit var scope: CoroutineScope
    private lateinit var pager: HistoryPager
    private lateinit var following: MutableState<Boolean>

    private fun page(): ChatSlice {
        val rows = (last downTo first).map { id ->
            SessionMessage(id = id, conversationId = cid, turnId = 1, seq = id,
                role = "assistant", kind = "message", content = "原文$id",
                status = "complete", createTime = id, updateTime = id)
        }
        return ChatSlice(start = 0, end = rows.size, total = rows.size, epoch = epoch, messages = rows)
    }

    private fun open() {
        restoration.setContent {
            holder = rememberSaveable(saver = ChatStateHolder.Saver) { ChatStateHolder(cid) }
            // 故意不复用 LazyListState，让恢复完全依赖消息 ID 和像素偏移。
            list = remember { LazyListState() }
            scope = rememberCoroutineScope()
            following = remember { mutableStateOf(holder.savedPosition(cid)?.getBoolean("bottom") ?: true) }
            pager = remember { HistoryPager(cid, scope, 160, { null }, read = { _, _, _ -> page() }) }
            val reading = pager
            DisposableEffect(reading) { onDispose { reading.cancel() } }
            LaunchedEffect(reading) { reading.updated() }
            val window = reading.window
            val chat = window?.chat?.entries.orEmpty()
            val headers = if (header) 1 else 0
            ChatScrollEffects(cid, holder, list, chat, headers, headers + chat.size, false,
                partial, following, false, reading, window, remember { mutableStateOf(null) })
            QingjiTheme(darkTheme = false) {
                Column {
                    MessageViewport(list, chat.isNotEmpty(), Modifier.size(300.dp, 320.dp), bottomInset = inset,
                        followsLatest = following.value) {
                        if (header) item(key = "header") { Text("分页头", Modifier.height(36.dp)) }
                        items(chat, key = { it.id }) {
                            Text(it.content.orEmpty(), Modifier.height(if (it.id == 53L && expanded) 140.dp else 46.dp))
                        }
                    }
                }
            }
        }
        ready()
    }

    private fun ready() {
        compose.waitUntil(6000) { pager.window != null && !pager.loading && list.layoutInfo.totalItemsCount > 1 }
        compose.waitForIdle()
    }

    private fun scroll(index: Int = 26, pixels: Int = 23) {
        compose.runOnIdle {
            following.value = false
            scope.launch { list.scrollToItem(index, pixels) }
        }
        compose.waitForIdle()
    }

    private fun anchor() = compose.runOnIdle { requireNotNull(list.readingAnchor()) }

    // 列表顶部有 12dp contentPadding。前一行的尾部也可能出现在 visibleItemsInfo 中。
    private fun checkItem(id: Long, offset: Int) {
        compose.runOnIdle {
            val target = list.layoutInfo.visibleItemsInfo.single { it.key == id }
            assertEquals(offset, -target.offset)
        }
    }

    private fun save(id: String = cid, tail: Boolean = false) {
        compose.runOnIdle { holder.rememberPosition(id, list, 160, tail) }
    }

    private fun reopen() {
        restoration.emulateSavedInstanceStateRestore()
        ready()
    }

    @Test fun g021RecreateAfterPrependingUsesIdOverIndex() {
        open()
        scroll()
        val before = anchor()
        checkItem(67, 23)
        save()
        first = 1
        reopen()
        assertEquals(before, anchor())
        checkItem(67, 23)
        compose.runOnIdle { assertEquals(66, list.firstVisibleItemIndex) }
    }

    @Test fun g022HeaderAtTopIsNeverASavedMessage() {
        header = true
        open()
        scroll(0, 0)
        val before = anchor()
        assertEquals(41L, before.first)
        assertTrue(before.second < 0)
        save()
        reopen()
        assertEquals(before, anchor())
        compose.onNodeWithText("分页头").assertIsDisplayed()
    }

    @Test fun g023ReopenAtBottomFollowsOnlyNewTail() {
        open()
        save(tail = true)
        last += 8
        reopen()
        compose.onNodeWithText("原文108").assertIsDisplayed()
        compose.runOnIdle { assertFalse(list.canScrollForward) }
    }

    @Test fun g024ReadingOlderMessageIgnoresStreamingAndAppends() {
        open()
        scroll()
        val before = anchor()
        compose.runOnIdle {
            partial.value = "模型输出"
            last += 4
            pager.updated()
        }
        ready()
        assertEquals(before, anchor())
        compose.runOnIdle { assertEquals(104L, pager.window!!.chat.entries.last().id) }
    }

    @Test fun g025ComposerHeightDoesNotPullHistoryToEnd() {
        open()
        scroll()
        val before = anchor()
        compose.runOnIdle { inset = 112.dp }
        compose.waitForIdle()
        assertEquals(before, anchor())
        compose.runOnIdle { inset = 12.dp }
        compose.waitForIdle()
        assertEquals(before, anchor())
    }

    @Test fun g026VisibleDraftGrowsWithoutShiftingPrecedingText() {
        open()
        scroll(10, 9)
        val before = anchor()
        val original = compose.onNodeWithText("原文53").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { expanded = true }
        val changed = compose.onNodeWithText("原文53").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(changed.height > original.height)
        assertEquals(original.top, changed.top, 1f)
        assertEquals(before, anchor())
    }

    @Test fun g027RecreateWithDetailAndUnsentDraft() {
        open()
        scroll()
        val before = anchor()
        save()
        compose.runOnIdle {
            holder.openDetail("TODO", 72)
            holder.draft = "还没说完"
        }
        last += 2
        reopen()
        compose.runOnIdle {
            assertTrue(holder.detailOpen)
            assertEquals(72L, holder.detailRecord)
            assertEquals("还没说完", holder.draft)
            holder.closeDetail()
        }
        assertEquals(before, anchor())
    }

    @Test fun g028DeletingOtherSessionDoesNotRemovePosition() {
        open()
        scroll()
        val before = anchor()
        save()
        scroll(45, 16)
        checkItem(86, 16)
        val other = anchor()
        save("another")
        compose.runOnIdle {
            assertEquals(other.first, holder.savedPosition("another")!!.getLong("message"))
            assertEquals(other.second, holder.savedPosition("another")!!.getInt("offset"))
            holder.removePosition("another")
        }
        reopen()
        compose.runOnIdle {
            assertNull(holder.savedPosition("another"))
            assertEquals(160, holder.savedPosition(cid)!!.getInt("limit"))
        }
        assertEquals(before, anchor())
    }

    @Test fun g029ScrollingPastOriginalQuestionNeverOffersAnotherNavigationMode() {
        open()
        scroll(12, 0)
        compose.onNodeWithText("原文53").assertIsDisplayed()
        scroll(26, 23)
        val before = anchor()
        compose.onNodeWithText("原文53").assertDoesNotExist()
        compose.onNodeWithText("查看草稿").assertDoesNotExist()
        compose.onNodeWithText("返回原处").assertDoesNotExist()
        save()
        reopen()
        assertEquals(before, anchor())
        checkItem(67, 23)
    }

    @Test fun g030BackToLatestAfterReadingUsesUpdatedTail() {
        open()
        scroll()
        compose.runOnIdle {
            last += 1
            pager.updated()
        }
        ready()
        compose.onNodeWithContentDescription("回到最新").assertIsDisplayed().performClick()
        compose.waitUntil(6000) { !list.canScrollForward }
        compose.onNodeWithText("原文101").assertIsDisplayed()
        compose.runOnIdle { assertTrue(following.value) }
    }
}
