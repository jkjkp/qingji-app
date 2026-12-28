package cn.jkp.qingji.domain.interaction

import java.time.LocalDateTime
import org.json.JSONObject

private val assignment = Regex("""[，,；;]\s*(?=(?:清空|去掉)?(?:标题|备注|分类|类别|金额|内容|开始|截止|起始|关闭|取消))""")
private val clearField = Regex("(?:清空|去掉)(备注|标题|开始时间|截止时间|开始日期|截止日期)")

/** 只拆明确的字段赋值。时间范围共用一个上下文，不能把后一端并进备注。 */
internal fun fieldCorrections(
    kind: String, current: JSONObject, input: String, now: LocalDateTime, hint: String?,
): DraftPatch? {
    val text = input.trim()
    val clear = clearField.matchEntire(text)?.groupValues?.get(1)
    if (clear!=null) {
        val key = when (clear) {
            "备注" -> "note"
            "标题" -> "title"
            "开始日期" -> "startDate"
            "截止日期" -> "dueDate"
            "开始时间" -> "startTime"
            else -> "dueTime"
        }
        if (kind=="task" || kind=="entry" && key in setOf("note","title")) return DraftPatch(mapOf(key to ""))
        return DraftPatch(question="这类记录没有该字段，请核对。")
    }
    val parts = assignment.split(text)
    if (parts.size<2 || parts.none { Regex("^(?:清空|去掉)?(?:标题|备注|分类|类别|金额|内容)").containsMatchIn(it) }) return null
    val (timing, other) = parts.partition { Regex("^(?:开始|起始|截止)").containsMatchIn(it) }
    val fields = linkedMapOf<String,String>()
    val clauses = if (timing.isEmpty()) other else other + timing.joinToString("，")
    for (part in clauses) {
        val patch = draftPatch(kind,current,part,now,hint)
            ?: return DraftPatch(question="有一项修改无法识别，请核对字段和值。")
        if (patch.question!=null) return DraftPatch(question=patch.question)
        if (patch.fields.keys.any { it in fields }) return DraftPatch(question="同一字段出现多次，请指明要保留的值。")
        fields.putAll(patch.fields)
    }
    return DraftPatch(fields)
}
