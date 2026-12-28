package cn.jkp.qingji.data.conversation.session

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

internal class SessionDamage(val unsupported: Boolean = false) :
    IOException(if (unsupported) "会话文件版本不受支持" else "会话文件校验失败，已保留原文件")

internal fun ByteArray.hex(): String = buildString(size * 2) {
    val digits = "0123456789abcdef"
    for (byte in this@hex) {
        append(digits[(byte.toInt() ushr 4) and 15])
        append(digits[byte.toInt() and 15])
    }
}

/** 只接受完整换行。按原始字节计数和校验，不能通过重新编码 JSON 计算摘要。 */
internal object SessionReplay {
    fun read(id: String, input: InputStream, source: File? = null): SessionState {
        var state: SessionState? = null
        val events = mutableListOf<SessionEvent>()
        var lastUser: SessionMessage? = null
        var transaction: String? = null
        val decoder = Charsets.UTF_8.newDecoder()
        val sha = MessageDigest.getInstance("SHA-256")
        var offset = 0L
        var bytes = ByteArray(4096)
        var size = 0
        val buffer = ByteArray(32768)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            for (i in 0 until n) {
                if (size == bytes.size) bytes = bytes.copyOf(size * 2)
                bytes[size++] = buffer[i]
                if (buffer[i] != 10.toByte()) continue
                offset += size
                try {
                    // 常规路径直接解码为 String。只有替代字符出现时才再次严格解码，
                    // 区分合法的 U+FFFD 与非法 UTF-8，避免每行创建同等大小的 CharBuffer。
                    val text = String(bytes, 0, size - 1, Charsets.UTF_8)
                    if ('\uFFFD' in text) decoder.decode(ByteBuffer.wrap(bytes, 0, size - 1))
                    val json = JSONObject(text)
                    val current = state
                    if (current == null) {
                        require(json.getString("t") == "header" && sessionUuid(json.getString("id")) == id)
                        if (json.getInt("v") != 1) throw SessionDamage(unsupported = true)
                        state = SessionState(id, json.getLong("createdAt"))
                    } else {
                        val tx = sessionUuid(json.getString("txId"))
                        require(transaction == null || transaction == tx)
                        if (json.getString("t") != "commit") {
                            transaction = tx
                            sha.update(bytes, 0, size)
                            val event = SessionCodec.decode(id, json)
                            if (event is SessionMessage && source != null && tx !in current.commits) {
                                require(event.id > current.maxMessage)
                                if (event.role == "user") lastUser = event
                                events.add(current.bodies.remember(source, event, offset - size, size))
                            } else events.add(event)
                        } else {
                            val hash = sha.digest().hex()
                            require(events.isNotEmpty() && json.getInt("count") == events.size)
                            require(hash == json.getString("sha256"))
                            val prior = current.commits.put(tx, hash)
                            if (prior == null) {
                                events.forEach(current::applyEvent)
                                current.validate(events)
                                current.restorePreview(lastUser)
                            } else require(prior == hash)
                            current.offset = offset
                            current.lastTxId = tx
                            transaction = null
                            lastUser = null
                            events.clear()
                        }
                    }
                } catch (e: SessionDamage) {
                    throw e
                } catch (_: Exception) {
                    // JSON 异常可能包含原始正文，不能向日志和界面传递。
                    throw SessionDamage()
                }
                size = 0
            }
        }
        return state?.takeIf { it.offset > 0 } ?: throw SessionDamage()
    }
}
