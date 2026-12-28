package cn.jkp.qingji.agent.structured

/**
 * 在交给 org.json 之前扫描原始文本。重复键会被 org.json 静默覆盖，
 * 嵌套深度也没有现成上限，两者都必须在解析前拦截。
 */
internal object JsonGuard {

    private class Frame(val isObject: Boolean) {
        val keys = HashSet<String>()
    }

    fun check(json: String, maxDepth: Int): ErrorCode? {
        val frames = ArrayDeque<Frame>()
        var inString = false
        var escaped = false
        var keyStart = 0
        var expectingKey = false
        var i = 0
        while (i < json.length) {
            val c = json[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> {
                        inString = false
                        val frame = frames.lastOrNull()
                        if (expectingKey && frame != null && frame.isObject) {
                            if (!frame.keys.add(unescape(json.substring(keyStart, i)))) {
                                return ErrorCode.DUPLICATE
                            }
                        }
                        expectingKey = false
                    }
                }
                i++
                continue
            }
            when (c) {
                '"' -> {
                    inString = true
                    escaped = false
                    keyStart = i + 1
                }
                '{' -> {
                    frames.addLast(Frame(isObject = true))
                    if (frames.size > maxDepth) return ErrorCode.TOO_DEEP
                    expectingKey = true
                }
                '[' -> {
                    frames.addLast(Frame(isObject = false))
                    if (frames.size > maxDepth) return ErrorCode.TOO_DEEP
                    expectingKey = false
                }
                '}', ']' -> {
                    frames.removeLastOrNull()
                    expectingKey = false
                }
                ',' -> expectingKey = frames.lastOrNull()?.isObject == true
                ':' -> expectingKey = false
            }
            i++
        }
        return null
    }

    /** 键名按解码后的值比较，避免 "a" 与 "\u0061" 绕过重复检测。 */
    private fun unescape(raw: String): String {
        if ('\\' !in raw) return raw
        val out = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c != '\\' || i + 1 >= raw.length) {
                out.append(c)
                i++
                continue
            }
            i++
            when (val next = raw[i]) {
                '"', '\\', '/' -> out.append(next)
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'u' -> {
                    val code = if (i + 4 < raw.length) {
                        raw.substring(i + 1, i + 5).toIntOrNull(16)
                    } else null
                    if (code != null) {
                        out.append(code.toChar())
                        i += 4
                    } else {
                        out.append(next)
                    }
                }
                else -> out.append(next)
            }
            i++
        }
        return out.toString()
    }
}
