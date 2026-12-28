package cn.jkp.qingji.ui.chat

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ChatSnapshotCacheTest {
    private fun snapshot(limit: Int = 40) = ChatSnapshotCache.Snapshot(limit, emptyList(), emptyList())

    @Test fun oversizedSnapshotDropsThePreviousCopy() {
        val cache = ChatSnapshotCache(budget = 1024)
        cache.put("a", snapshot())
        cache.put("a", snapshot(440))
        assertNull(cache.get("a"))
        val row = cn.jkp.qingji.data.conversation.session.SessionMessage(
            conversationId = "a", seq = 1, role = "user", kind = "message", status = "complete",
            content = "a".repeat(300), createTime = 0, updateTime = 0)
        cache.put("b", ChatSnapshotCache.Snapshot(40, listOf(row), emptyList()))
        assertNull(cache.get("b"))
    }

    @Test fun titleAndSnapshotBudgetsAreIndependent() {
        val cache = ChatSnapshotCache(capacity = 2)
        for (id in listOf("a", "b", "c")) cache.rememberTitle(id, "标题$id")
        org.junit.Assert.assertEquals("", cache.title("a"))
        org.junit.Assert.assertEquals("标题c", cache.title("c"))
        cache.put("b", snapshot())
        cache.get("a")
        cache.get("b")
        org.junit.Assert.assertEquals(ChatSnapshotCache.Stats(1, 1, 0), cache.stats())
        cache.clear()
        org.junit.Assert.assertEquals("", cache.title("c"))
    }

    @Test fun evictsLeastRecentlyUsedBeyondCapacity() {
        val cache = ChatSnapshotCache()
        (1L..5L).forEach { cache.put(it.toString(), snapshot()) }
        cache.get("1") // 命中后 1 变成最新，2 最旧
        cache.put("6", snapshot())
        assertNotNull(cache.get("1"))
        assertNull(cache.get("2"))
        (3L..6L).forEach { assertNotNull(cache.get(it.toString())) }
    }

    @Test fun ignoresEmptyConversationAndSupportsRemoveAndClear() {
        val cache = ChatSnapshotCache()
        cache.put("", snapshot())
        assertNull(cache.get(""))
        cache.put("7", snapshot())
        assertNotNull(cache.get("7"))
        cache.remove("7")
        assertNull(cache.get("7"))
        cache.put("8", snapshot())
        cache.rememberTitle("8", "标题")
        cache.pendingCount = 1
        cache.clear()
        assertNull(cache.get("8"))
        org.junit.Assert.assertEquals("", cache.title("8"))
        org.junit.Assert.assertEquals(0, cache.pendingCount)
    }
}
