package cn.jkp.qingji.data.conversation.session

import org.json.JSONObject
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

/** 一次只编码一行。搬迁可能包含上万条消息，写临时文件时仍只生成一个提交。 */
internal class SessionWriter(
    private val output: OutputStream,
    val txId: String = UUID.randomUUID().toString(),
) {
    private val digest = MessageDigest.getInstance("SHA-256")
    private var count = 0
    var size = 0L
        private set

    private fun line(json: JSONObject, event: Boolean = false) {
        val bytes = (json.toString() + "\n").toByteArray()
        if (event) digest.update(bytes)
        output.write(bytes)
        size += bytes.size
    }

    fun header(state: SessionState) {
        line(JSONObject().put("v", 1).put("t", "header").put("id", state.id).put("createdAt", state.createdAt))
    }

    fun append(event: SessionEvent) {
        line(SessionCodec.encode(event, txId), event = true)
        count++
    }

    fun finish(): String {
        require(count > 0)
        val hash = digest.digest().hex()
        line(JSONObject().put("t", "commit").put("txId", txId).put("count", count).put("sha256", hash))
        output.flush()
        return hash
    }
}
