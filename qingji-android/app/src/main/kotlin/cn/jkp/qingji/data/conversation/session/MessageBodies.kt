package cn.jkp.qingji.data.conversation.session

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

/** 同一会话锁内，已提交前缀不会被覆盖。长会话只对选中的消息读取正文。 */
internal class MessageBodies {
    private data class Range(val start: Long, val size: Int)
    private val ranges = mutableMapOf<Long, Range>()
    private val possibleWidgets = mutableSetOf<Long>()
    fun mayHaveWidget(row: SessionMessage) = row.id in possibleWidgets || row.content?.contains("{\"type\"") == true

    private var file: File? = null

    fun remember(source: File, message: SessionMessage, start: Long, size: Int): SessionMessage {
        if (start + size <= 512 * 1024) return message
        if (message.role == "assistant" && mayHaveWidget(message)) possibleWidgets.add(message.id)
        file = source
        ranges[message.id] = Range(start, size)
        return message.copy(content = null, payload = null)
    }

    fun read(rows: List<SessionMessage>): List<SessionMessage> {
        val source = file ?: return rows
        if (rows.isEmpty()) return rows
        return RandomAccessFile(source, "r").use { input ->
            rows.map { row ->
                val range = ranges[row.id] ?: return@map row
                input.seek(range.start)
                val bytes = ByteArray(range.size)
                input.readFully(bytes)
                val decoded = SessionCodec.decode(row.conversationId, JSONObject(String(bytes, Charsets.UTF_8)))
                    as SessionMessage
                check(decoded.id == row.id && decoded.seq == row.seq)
                // 后来的 compact 和 resumeAt 可以改变压缩状态与回合归属。
                row.copy(content = decoded.content, payload = decoded.payload)
            }
        }
    }
}
