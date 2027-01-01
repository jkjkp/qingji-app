package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.InteractionType
import org.json.JSONArray
import org.json.JSONObject

private fun String?.versionedQuestion() = this != null && contains("\"draftProtocol\"") &&
    runCatching { JSONObject(this).optInt("draftProtocol") >= CURRENT_PROTOCOL }.getOrDefault(false)

internal val SessionInteraction.isInlineQuestion: Boolean
    get() = type == InteractionType.Choice && definition.versionedQuestion()

internal fun SessionTurn?.usesQuestionProtocol() = this?.params.versionedQuestion()
internal fun SessionMessage.hasQuestionProtocol() = payload.versionedQuestion()

/** 数字仅在当前会话内有效。选项保留每个候选项各自的版本，不能用顺序替代目标。 */
internal data class QuestionTarget(val interactionId: Long, val revision: Int, val proposalId: Long) {
    fun json() = JSONObject().put("interactionId", interactionId).put("revision", revision).put("proposalId", proposalId)

    companion object {
        fun read(entry: JSONObject): List<QuestionTarget> {
            if (!entry.has("targets")) return emptyList()
            val rows = requireNotNull(entry.optJSONArray("targets")) { "请列出有效候选项。" }
            require(rows.length() in 1..50) { "候选项数量无效。" }
            return List(rows.length()) { index ->
                val item = requireNotNull(rows.optJSONObject(index)) { "候选项格式无效。" }
                require(item.keys().asSequence().toSet() == setOf("interactionId", "revision", "proposalId"))
                fun id(key: String): Long {
                    val value = item.opt(key)
                    require(value is Int || value is Long) { "请使用整数编号。" }
                    return (value as Number).toLong().also { require(it > 0) }
                }
                val version = id("revision")
                require(version <= Int.MAX_VALUE)
                QuestionTarget(id("interactionId"), version.toInt(), id("proposalId"))
            }.also { list ->
                require(list.distinctBy { it.proposalId }.size == list.size) { "候选项不能重复。" }
            }
        }
    }
}

internal data class QuestionOption(
    val id: String,
    val label: String,
    val value: String,
    val action: String,
    val categoryId: Long?,
    val targets: List<QuestionTarget> = emptyList(),
) {
    fun targetList() = targets.takeIf { it.isNotEmpty() }?.let { list -> JSONArray(list.map { it.json() }) }
    fun json() = JSONObject().put("id", id).put("label", label).put("value", value)
        .put("action", action).put("category_id", categoryId).put("targets", targetList())
}

/** 只从已声明的结构字段读取行为。旧模型的字符串选项按原文作为普通回答，不授予特殊动作。 */
internal data class QuestionDefinition(
    val question: String, val options: List<QuestionOption>, val basisMessageIds: List<Long> = emptyList(),
) {
    fun json(call: String) = JSONObject().put("draftProtocol", CURRENT_PROTOCOL).put("presentedCallId", call)
        .put("question", question).put("options", JSONArray(options.map { it.json() }))
        .put("basisMessageIds",basisMessageIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it) })

    companion object {
        /** 只读来源和本次回答、可操作目标分开存放。没有该字段的旧问卡保持原样。 */
        fun basisMessageIds(data: JSONObject): List<Long> {
            if (!data.has("basisMessageIds")) return emptyList()
            val ids = requireNotNull(data.optJSONArray("basisMessageIds")) { "请用数组列出问题依据的消息编号。" }
            require(ids.length() in 1..8) { "请提供一至八条问题依据。" }
            return List(ids.length()) { i ->
                val id = ids.opt(i)
                require(id is Int || id is Long) { "问题依据需要真实的消息编号。" }
                (id as Number).toLong().also { require(it>0) { "问题依据的消息编号无效。" } }
            }.also { require(it.distinct().size==it.size) { "问题依据不能重复。" } }
        }

        fun read(raw: String): QuestionDefinition {
            val data = runCatching { JSONObject(raw) }.getOrNull() ?: throw IllegalArgumentException("问题格式不正确")
            require(!data.has("draftProtocol") || data.opt("draftProtocol") == CURRENT_PROTOCOL) { "该问题版本暂不支持。" }
            val question = data.requiredText("question")
            val items = if (!data.has("options")) JSONArray()
                else requireNotNull(data.optJSONArray("options")) { "选项格式不正确" }
            require(items.length() == 0 || items.length() in 2..4) { "可以直接提问，或提供 2 到 4 个选项。" }
            val labelsOnly = items.opt(0) is String && !data.has("draftProtocol")
            val options = List(items.length()) { index ->
                val entry = items.opt(index)
                if (labelsOnly) {
                    require(entry is String && entry.isNotBlank()) { "选项不能为空或混用不同格式" }
                    QuestionOption("option_" + (index + 1), entry, entry, "select", null)
                } else {
                    require(entry is JSONObject) { "选项格式不正确" }
                    val action = if (entry.has("action")) entry.requiredText("action") else "select"
                    require(action in setOf("select", "enter_amount")) { "选项动作无效" }
                    val category = if (!entry.has("category_id")) null else {
                        val id = entry.opt("category_id")
                        require((id is Int || id is Long) && entry.optLong("category_id") > 0 && action == "select") {
                            "类别选项需要有效的类别 ID"
                        }
                        entry.optLong("category_id")
                    }
                    val targets = QuestionTarget.read(entry)
                    require(targets.isEmpty() || (action == "select" && category == null)) { "候选项只能用于选择。" }
                    QuestionOption(entry.requiredText("id"), entry.requiredText("label"),
                        entry.requiredText("value"), action, category, targets)
                }
            }
            require(options.distinctBy { it.id }.size == options.size) { "选项 ID 不能重复" }
            require(options.distinctBy { it.label.trim() }.size == options.size) { "选项文字不能重复" }
            return QuestionDefinition(question, options, basisMessageIds(data))
        }

        private fun JSONObject.requiredText(key: String): String =
            requireNotNull((opt(key) as? String)?.takeIf { it.isNotBlank() }) { "问题中的 " + key + " 不能为空" }
    }
}
