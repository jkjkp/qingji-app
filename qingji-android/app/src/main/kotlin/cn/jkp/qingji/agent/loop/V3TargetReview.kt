package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.exactLong
import cn.jkp.qingji.data.conversation.requireDraft
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal fun JSONObject.targetDecision(): V3Assessment {
    if (length()==1 && opt("result")=="clarify") return V3Assessment.Clarify
    val raw=optJSONArray("proposalIds")
    if (length()!=2 || opt("result")!="supported" || raw==null || raw.length() !in 1..50)
        return V3Assessment.Unavailable
    val ids=mutableSetOf<Long>()
    repeat(raw.length()) {
        val id=raw.opt(it)
        if (id !is Long && id !is Int) return V3Assessment.Unavailable
        val n=(id as Number).toLong()
        if (n<=0 || !ids.add(n)) return V3Assessment.Unavailable
    }
    return V3Assessment.Selection(ids)
}

/** 核对端没有主模型的调用。两次判断必须与真实卡片、版本和本轮可见项目完全匹配。 */
internal suspend fun Completion.Success.matchTargets(
    repo: TurnRepository, turn: SessionTurn, request: JSONArray, decision: V3Assessment,
): V3Assessment {
    if (decision !is V3Assessment.Selection) return decision
    val action=calls.single()
    return try {
        val args=action.objectArgs()
        val id=args.exactLong("interactionId")
        val version=args.exactLong("revision")
        val candidates=JSONObject(request.getJSONObject(0).getString("content")).getJSONArray("recentSubjects")
        val shown=List(candidates.length()) { candidates.getJSONObject(it) }.filter {
            it.exactLong("interactionId")==id && it.exactLong("revision")==version &&
                it.opt("decision")=="pending" && it.opt("status")=="placed"
        }.map { it.exactLong("proposalId") }.toSet()
        val current=repo.inspectSession(turn.conversationId) { state ->
            val card=requireNotNull(state.interactions[id])
            require(card.revision.toLong()==version)
            state.requireDraft(card,allowSuspended=true).rows.map { it.id }.toSet()
        }
        val proposed=when {
            action.name=="cancel_proposal" -> current
            args.has("changes") -> {
                val changes=args.getJSONArray("changes")
                require(changes.length() in 1..50)
                List(changes.length()) { changes.getJSONObject(it).exactLong("proposalId") }.toSet()
            }
            else -> setOf(args.exactLong("proposalId"))
        }
        if (proposed==decision.ids && current.containsAll(proposed) && shown.containsAll(proposed))
            V3Assessment.Supported else V3Assessment.Clarify
    } catch (_: IllegalArgumentException) {
        V3Assessment.Unavailable
    } catch (_: JSONException) {
        V3Assessment.Unavailable
    }
}
