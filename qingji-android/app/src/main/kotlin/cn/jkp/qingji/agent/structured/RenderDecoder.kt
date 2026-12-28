package cn.jkp.qingji.agent.structured

import cn.jkp.qingji.agent.transport.Completion
import org.json.JSONException
import org.json.JSONObject

/** 展示失败类别。只在内部与测试使用，界面只显示 [RenderOutcome.userMessage]。 */
enum class RenderErrorCode {
    INCOMPLETE,
    MIXED_CONTENT,
    MULTIPLE_CALLS,
    UNKNOWN_TOOL,
    TOO_LONG,
    TOO_DEEP,
    DUPLICATE,
    INVALID_SHAPE,
    BAD_VERSION,
    LOCAL_BLOCK,
    OUT_OF_SCOPE,
    UNBOUND_SOURCE,
    UNBOUND_COLUMN,
    UNBOUND_STYLE,
    UNBOUND_TEXT,
}

sealed interface RenderOutcome {
    data class Ready(val message: DisplayMessage) : RenderOutcome
    data class Rejected(val code: RenderErrorCode, val detail: String) : RenderOutcome
    data class Unavailable(val message: String) : RenderOutcome

    fun isReady(): Boolean = this is Ready

    /** 固定中文提示，不回显协议、JSON、类型名、密钥或内部错误。 */
    fun userMessage(): String = when (this) {
        is Ready -> ""
        is Unavailable -> message
        is Rejected -> when (code) {
            RenderErrorCode.INCOMPLETE -> "回答未完整生成，请重试"
            RenderErrorCode.TOO_LONG, RenderErrorCode.TOO_DEEP -> "回答内容过长，未能完整展示，请重试"
            RenderErrorCode.MIXED_CONTENT, RenderErrorCode.MULTIPLE_CALLS,
            RenderErrorCode.UNKNOWN_TOOL, RenderErrorCode.OUT_OF_SCOPE,
            -> "这次回答的展示方式无法使用，请重试"
            RenderErrorCode.INVALID_SHAPE, RenderErrorCode.BAD_VERSION,
            RenderErrorCode.DUPLICATE, RenderErrorCode.LOCAL_BLOCK,
            -> "这次回答的格式无法展示，请重试"
            RenderErrorCode.UNBOUND_SOURCE, RenderErrorCode.UNBOUND_COLUMN,
            RenderErrorCode.UNBOUND_STYLE, RenderErrorCode.UNBOUND_TEXT,
            -> "回答与本次查询的数据不一致，请重试"
        }
    }
}

/**
 * C 展示工具的解码入口。分片由既有 SSE 客户端按 call ID 拼接，
 * 这里只接受“正文为空、单个 render_message、正常终止”的完整参数，
 * 顺序为限流与原始扫描 → 根结构 → 场景白名单 → 目录绑定。
 */
object RenderDecoder {
    const val MAX_RESPONSE_BYTES = 64 * 1024
    const val MAX_BLOCK_BYTES = 16 * 1024
    const val MAX_DEPTH = 10

    fun decode(completion: Completion, catalog: RenderCatalog?, allowed: Set<ModelKind>): RenderOutcome {
        if (completion is Completion.Failure) return RenderOutcome.Unavailable(completion.message)
        completion as Completion.Success
        if (completion.finishReason != "tool_calls") {
            return RenderOutcome.Rejected(RenderErrorCode.INCOMPLETE, "finish=${completion.finishReason}")
        }
        if (completion.text.isNotBlank()) {
            return RenderOutcome.Rejected(RenderErrorCode.MIXED_CONTENT, "工具调用夹带正文")
        }
        val call = completion.calls.singleOrNull()
            ?: return RenderOutcome.Rejected(
                if (completion.calls.isEmpty()) RenderErrorCode.INCOMPLETE else RenderErrorCode.MULTIPLE_CALLS,
                "调用数量不符",
            )
        if (call.name != RenderContract.TOOL_NAME) {
            return RenderOutcome.Rejected(RenderErrorCode.UNKNOWN_TOOL, "非展示调用")
        }
        return decodeArguments(call.arguments, catalog, allowed)
    }

    fun decodeArguments(arguments: String, catalog: RenderCatalog?, allowed: Set<ModelKind>): RenderOutcome {
        val bytes = arguments.toByteArray(Charsets.UTF_8).size
        if (bytes > MAX_RESPONSE_BYTES) {
            return RenderOutcome.Rejected(RenderErrorCode.TOO_LONG, "响应 $bytes 字节超过上限")
        }
        JsonGuard.check(arguments, MAX_DEPTH)?.let { return reject(it) }
        val raw = try {
            JSONObject(arguments)
        } catch (_: JSONException) {
            return RenderOutcome.Rejected(RenderErrorCode.INCOMPLETE, "参数不是完整 JSON")
        }
        // 单块限额按原始块文本计算，避免先展开成大对象再判断。
        raw.optJSONArray("blocks")?.let { blocks ->
            for (i in 0 until blocks.length()) {
                val block = blocks.optJSONObject(i) ?: continue
                if (block.toString().toByteArray(Charsets.UTF_8).size > MAX_BLOCK_BYTES) {
                    return RenderOutcome.Rejected(RenderErrorCode.TOO_LONG, "单块超过 ${MAX_BLOCK_BYTES} 字节")
                }
            }
        }
        val parsed = when (val result = StructuredProtocol.parseModelWire(arguments)) {
            is ParseResult.Invalid -> return reject(result.code)
            is ParseResult.Valid -> result.value
        }
        parsed.firstOrNull { it.kind !in allowed }?.let {
            return RenderOutcome.Rejected(RenderErrorCode.OUT_OF_SCOPE, "${it.kind.wire} 不在本次范围")
        }
        RenderBinder.bind(parsed, catalog)?.let { return reject(it) }
        return RenderOutcome.Ready(DisplayMessage(parsed.map { DisplayBlock.Model(it) }))
    }

    private fun reject(code: ErrorCode): RenderOutcome = RenderOutcome.Rejected(map(code), code.name)

    private fun map(code: ErrorCode): RenderErrorCode = when (code) {
        ErrorCode.BAD_JSON, ErrorCode.BAD_ROOT, ErrorCode.FIELD_MISSING, ErrorCode.FIELD_UNKNOWN,
        ErrorCode.FIELD_INVALID, ErrorCode.UNKNOWN_BLOCK,
        -> RenderErrorCode.INVALID_SHAPE
        ErrorCode.BAD_VERSION -> RenderErrorCode.BAD_VERSION
        ErrorCode.LOCAL_NOT_ALLOWED -> RenderErrorCode.LOCAL_BLOCK
        ErrorCode.TOO_MANY_BLOCKS, ErrorCode.TOO_LONG -> RenderErrorCode.TOO_LONG
        ErrorCode.TOO_DEEP -> RenderErrorCode.TOO_DEEP
        ErrorCode.DUPLICATE -> RenderErrorCode.DUPLICATE
        ErrorCode.UNBOUND_SOURCE -> RenderErrorCode.UNBOUND_SOURCE
        ErrorCode.UNBOUND_COLUMN -> RenderErrorCode.UNBOUND_COLUMN
        ErrorCode.UNBOUND_STYLE -> RenderErrorCode.UNBOUND_STYLE
        ErrorCode.UNBOUND_TEXT -> RenderErrorCode.UNBOUND_TEXT
    }
}
