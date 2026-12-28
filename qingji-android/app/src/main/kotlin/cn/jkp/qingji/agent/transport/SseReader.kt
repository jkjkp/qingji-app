package cn.jkp.qingji.agent.transport

import java.io.InputStream

internal class InvalidStream : Exception()

/** 按空行分发事件。由同一个 UTF-8 解码器跨网络分片读取。 */
internal fun InputStream.readEvents(accept: (String) -> Unit) {
    val data = mutableListOf<String>()
    val reader = bufferedReader()
    var first = true
    while (true) {
        val raw = reader.readLine() ?: throw InvalidStream()
        val line = if (first) raw.removePrefix("\uFEFF") else raw
        first = false
        when {
            line.isEmpty() && data.isNotEmpty() -> {
                val value = data.joinToString("\n")
                data.clear()
                if (value.trim() == "[DONE]") return
                accept(value)
            }
            line == "data" -> data.add("")
            line.startsWith("data:") -> data.add(line.substring(5).removePrefix(" "))
            line == "event: error" -> throw InvalidStream()
        }
    }
}
