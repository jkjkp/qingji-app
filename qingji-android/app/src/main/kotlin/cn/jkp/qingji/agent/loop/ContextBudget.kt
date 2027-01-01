package cn.jkp.qingji.agent.loop

/** 非 ASCII 按 UTF-16 单元，ASCII 按约三字符一个 token 保守估计。 */
internal fun estimate(text: String): Int {
    val ascii = text.count { it.code < 128 }
    return text.length - ascii + (ascii+2)/3
}
