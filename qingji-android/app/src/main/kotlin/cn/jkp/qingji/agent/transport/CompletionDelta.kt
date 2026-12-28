package cn.jkp.qingji.agent.transport

import org.json.JSONObject

data class ToolCall(val id: String, val name: String, val arguments: String)

sealed interface Completion {
    data class Success(val text: String, val calls: List<ToolCall>, val finishReason: String) : Completion
    data class Failure(val code: String, val message: String) : Completion
}

private fun JSONObject.fragment(key: String): String =
    if (isNull(key)) "" else get(key) as? String ?: throw InvalidStream()

internal class CompletionDelta {
    private class Parts {
        val id = StringBuilder()
        val name = StringBuilder()
        val arguments = StringBuilder()
    }

    private val calls = sortedMapOf<Int, Parts>()
    private val text = StringBuilder()
    private var reason: String? = null

    fun append(frame: String, token: () -> Unit, emit: (String) -> Unit) {
        val root = JSONObject(frame)
        if (root.has("error")) throw InvalidStream()
        val choices = root.getJSONArray("choices")
        if (choices.length() == 0 && root.has("usage")) return
        if (choices.length() != 1 || reason != null) throw InvalidStream()
        val choice = choices.getJSONObject(0)
        val delta = choice.getJSONObject("delta")
        val content = delta.fragment("content")
        if (content.isNotEmpty() || delta.fragment("reasoning_content").isNotEmpty()) token()
        if (content.isNotEmpty()) {
            text.append(content)
            emit(content)
        }
        if (!delta.isNull("tool_calls")) {
            val chunks = delta.getJSONArray("tool_calls")
            repeat(chunks.length()) {
                val chunk = chunks.getJSONObject(it)
                val index = chunk.get("index") as? Int ?: throw InvalidStream()
                if (index < 0) throw InvalidStream()
                val part = calls.getOrPut(index) { Parts() }
                part.id.append(chunk.fragment("id"))
                if (!chunk.isNull("function")) {
                    val fn = chunk.getJSONObject("function")
                    part.name.append(fn.fragment("name"))
                    part.arguments.append(fn.fragment("arguments"))
                }
                if (part.id.isNotEmpty() || part.name.isNotEmpty() || part.arguments.isNotEmpty()) token()
            }
        }
        reason = choice.fragment("finish_reason").ifBlank { null }
    }

    fun finish(): Completion.Success {
        val stop = reason ?: throw InvalidStream()
        // 截断时保留停止原因，绝不交出半截工具调用。
        if (stop == "length") return Completion.Success(text.toString(), emptyList(), stop)
        if ((stop == "tool_calls") != calls.isNotEmpty()) throw InvalidStream()
        val results = calls.values.mapIndexed { index, part ->
            if (calls[index] !== part || part.id.isBlank() || part.name.isBlank()) throw InvalidStream()
            ToolCall(part.id.toString(), part.name.toString(), part.arguments.toString())
        }
        if (results.distinctBy { it.id }.size != results.size) throw InvalidStream()
        return Completion.Success(text.toString(), results, stop)
    }
}
