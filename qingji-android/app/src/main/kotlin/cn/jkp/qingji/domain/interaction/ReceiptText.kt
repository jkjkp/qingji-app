package cn.jkp.qingji.domain.interaction

// Only assistant copy is checked. User text and proposed record fields can contain code.
private val receiptStatus = Regex(""""status"\s*:\s*"(done|cancelled|pending|undone)"""")
private val receiptKey = Regex(""""(request_id|saved_task|saved_entry|saved_idea)"\s*:""")

internal fun String.containsInternalReceipt(): Boolean {
    if ("【本机执行结果】" in this) return true
    if ("status" !in this) return false
    val plain = replace("\\\"", "\"")
    return receiptStatus.containsMatchIn(plain) && receiptKey.containsMatchIn(plain)
}

internal const val UNVERIFIED_REPLY = "上条回复无法核实，请查看记录确认保存情况。"
