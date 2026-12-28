package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.data.conversation.session.SessionMessage

/**
 * 进程级会话快照：切标签或切会话时首帧直接渲染上次的消息与映射结果，不再先空一帧再等 Room Flow 重查与后台映射；
 * 新数据仍由 Flow 刷新覆盖，卡片与交互状态不以此为准。由 AppContainer 持有，生命周期与容器一致，可随新容器在测试中重置。
 */
internal class ChatSnapshotCache(private val capacity: Int = 5, private val budget: Long = 4L * 1024 * 1024) {
    class Snapshot(
        val limit: Int,
        val messages: List<SessionMessage>,
        val entries: List<ChatEntry>,
        val summaries: Int = 0,
    ) {
        // 以原文、序列化数据与渲染对象的估算开销控制驻留量，不持有超长历史页。
        val weight = entries.size * 512L + messages.sumOf {
            256L + 4L * (it.content.orEmpty().length + it.payload.orEmpty().length)
        }
    }

    private val snapshots = object : LinkedHashMap<String, Snapshot>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Snapshot>?) = size > capacity
    }

    // 首帧只保留少量标题和一个数量，不驻留队列正文或完整历史列表。
    private val titles = LinkedHashMap<String, String>()
    @Volatile var pendingCount = 0
    @Synchronized fun title(id: String) = titles[id].orEmpty()
    @Synchronized fun rememberTitle(id: String, title: String) {
        titles.remove(id)
        if (id.isNotEmpty() && title.length <= 256) titles[id] = title
        if (titles.size > capacity) titles.remove(titles.keys.first())
    }

    data class Stats(val hits: Long, val misses: Long, val estimatedBytes: Long)
    private var hits = 0L
    private var misses = 0L
    @Synchronized fun stats() = Stats(hits, misses, snapshots.values.sumOf { it.weight })
    @Synchronized fun get(cid: String): Snapshot? = snapshots[cid].also {
        if (it == null) misses++ else hits++
    }
    @Synchronized fun put(cid: String, snapshot: Snapshot) {
        if (cid.isEmpty()) return
        snapshots.remove(cid)
        if (snapshot.weight > budget || snapshot.limit > cn.jkp.qingji.data.conversation.session.CHAT_WINDOW) return
        snapshots[cid] = snapshot
        while (snapshots.values.sumOf { it.weight } > budget) snapshots.remove(snapshots.keys.first())
    }
    @Synchronized fun remove(cid: String) {
        snapshots.remove(cid)
        titles.remove(cid)
        pendingCount = 0
    }
    @Synchronized fun clear() {
        snapshots.clear()
        titles.clear()
        pendingCount = 0
    }
}
