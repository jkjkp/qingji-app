package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.InteractionType
import org.json.JSONArray
import org.json.JSONObject

/**
 * 只压缩请求视图，不改会话文件。当前输入、显式引用、候选操作和真实来源先占位。
 * 旧消息取连续后缀；更早的纠正、手改和未决问题保留稳定指针，可用历史工具回读。
 */
internal class ContextProjection(
    private val memory: ConversationMemory, private val data: JSONObject, maximum: Int,
) {
    val visible = mutableSetOf<Long>()
    private val subjects = JSONArray()
    private val questions = JSONArray()
    private val references = linkedSetOf<Long>()
    private val history = mutableListOf<JSONObject>()
    private val anchors = mutableListOf<JSONObject>()
    private val summary = JSONObject()
    private var remaining = maximum
    private fun cost(data: JSONObject) = estimate(assistant(data.toString()).toString())+2
    private fun reserve(data: JSONObject, margin: Int = 0): Boolean {
        val amount = cost(data)
        if (amount+margin > remaining) return false
        remaining -= amount
        return true
    }

    fun collect(): Boolean {
        data.put("history", JSONArray()).put("recentQuestions",questions)
            .put("recentSubjects",subjects).put("summary",summary)
        // 为摘要标记及序号范围预留空间。短会话宁可保留完整消息，也不造摘要。
        remaining -= 80
        if (!reserve(data)) return false
        val direct = memory.referenced
        val target = memory.activeReference
        val rows = memory.cards
        if (target != null) {
            val card = rows.firstOrNull { it.id == direct }
            val valid = card != null && card.revision == target.optInt("revision") &&
                card.messageId == target.optLong("messageId") && card.decisionStatus == DecisionStatus.Pending &&
                memory.referenceBatch == card.batchId
            data.put("referenceCurrent",valid)
        }
        val seen = mutableSetOf<Long>()
        // 必要时同时保留最近取消的事项和未决的旧操作，不能只选最后一条或总把未决项放在最前。
        val latest = rows.filter { it.type == InteractionType.Proposal }
            .maxWithOrNull(compareBy({ it.updatedTime }, { it.id }))
        val top = listOfNotNull(rows.firstOrNull { it.id == direct }, rows.firstOrNull(memory::question), latest,
            rows.firstOrNull { it.type==InteractionType.Proposal && it.decisionStatus==DecisionStatus.Pending })
        val firstGroup = top.distinctBy { it.id }
        for (card in firstGroup + rows) {
            if (!seen.add(card.id)) continue
            val required = card.id == direct
            if (memory.question(card)) {
                val fact = memory.questionFact(card)
                if ((questions.length() < 6 || required) && reserve(fact)) {
                    questions.put(fact)
                    remember(fact)
                } else if (required) return false else summary.put("otherQuestions",true)
            } else if (card.type == InteractionType.Proposal) {
                val items = memory.rows(card)
                val selected = target?.optLong("item")
                for (p in items.sortedByDescending { required && it.id == selected }) {
                    if (subjects.length() >= 10) {
                        summary.put("otherSubjects",true)
                        break
                    }
                    val fact = memory.operation(card,p)
                    if (reserve(fact)) {
                        subjects.put(fact)
                        remember(fact)
                    } else if (required && (selected == p.id || items.size == 1)) return false
                    else summary.put("otherSubjects",true)
                }
            }
            if (card == firstGroup.lastOrNull()) sources()
        }
        sources()
        recent()
        // 历史工具行往往没有正文。把已展示的问题放回当时的位置，避免简短答复脱离问句。
        // 只补充本次可见的事实，先保原话，窗口不足时仍能按 recentQuestions 查回。
        for (i in 0 until questions.length()) {
            val fact = questions.getJSONObject(i)
            val row = history.singleOrNull { it.getLong("messageId")==fact.getLong("messageId") } ?: continue
            val item = fact.only("interactionId","question","decision","subject","basisMessageIds")
            if (reserve(JSONObject().put("question",item))) row.put("question",item)
        }
        data.put("history",JSONArray(history.sortedBy { it.getLong("seq") }))
        if (anchors.isNotEmpty()) summary.put("anchors",JSONArray(anchors.sortedBy { it.getLong("seq") }))
        return true
    }

    private fun remember(fact: JSONObject) {
        references.add(fact.optLong("subject"))
        fact.optJSONArray("basisMessageIds")?.let { ids ->
            repeat(ids.length()) { references.add(ids.getLong(it)) }
        }
        references.addAll(fact.originIds())
        references.add(fact.optLong("responseMessageId"))
    }

    private fun sources() {
        val ids = references.asSequence().filter { it > 0 }.flatMap { memory.inputGroup(it) }
            .filterNot { it in visible }.toCollection(linkedSetOf())
        references.clear()
        for (id in ids) {
            val row = memory.previous(id)?.takeIf { it.role == "user" } ?: continue
            val data = memory.historical(memory.bodies(listOf(row)).single()) ?: continue
            if (reserve(data)) {
                history.add(data)
                visible.add(id)
            } else summary.put("sourceLookupRequired",true)
        }
    }

    private fun recent() {
        var compact = false
        var scanned = 0
        for (row in memory.preceding(Long.MAX_VALUE)) {
            if (row.id in visible) continue
            val fact = memory.historical(row) ?: continue
            if (!compact && ++scanned <= 96 && reserve(fact,minOf(320,remaining / 5))) {
                history.add(fact)
                if (row.role == "user" && fact.has("text")) visible.add(row.id)
                continue
            }
            if (!compact) {
                summary.put("throughSeq",row.seq).put("partial",true)
                compact = true
            }
            if (anchors.size >= 8 || remaining < 60 || ++scanned > 160) break
            if (row.role != "user" && !fact.has("interactionIds") &&
                row.kind !in setOf("execution_result","undo_note","draft_receipt")) continue
            val anchor = fact.only("messageId","seq","role","kind","interactionIds","interactionId","replyToMessageId")
            if (fact.has("text")) {
                val text = fact.getString("text")
                anchor.put("excerpt",text.take(text.safeBoundary(80)))
            }
            if (reserve(anchor)) anchors.add(anchor)
        }
    }
}
