package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.tools.reminderToolValue
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.QuestionTarget
import cn.jkp.qingji.data.conversation.exactLong
import cn.jkp.qingji.data.conversation.prepareTaskEdit
import cn.jkp.qingji.data.conversation.requireReminderChoice
import cn.jkp.qingji.data.conversation.taskFields
import cn.jkp.qingji.data.task.TaskDetailsInput
import java.time.DateTimeException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * 只读复核本轮候选的待办字段。未声明的设置默认值无法从请求得知，保持缺省。
 * 不解析用户文字，不访问业务库，不生成字段来源或授权。最终版本与操作资格仍由事务重新核实。
 */
internal fun Completion.Success.taskProjection(request: JSONArray): JSONArray? {
    if (calls.isEmpty() || calls.size>50) return null
    return try {
        val header = request.getJSONObject(0)
        require(header.opt("role")=="assistant")
        val context = JSONObject(header.getString("content"))
        require(context.opt("kind")=="conversation_context")
        val views = JSONArray()
        val single = calls.singleOrNull()
        if (single?.name=="update_proposal") {
            context.projectChanges(single.objectArgs(),views)
        } else {
            require(!context.has("activeReference") && context.selectedTargets().isEmpty() && calls.all { it.writes() })
            for (call in calls) {
                if (call.name!="propose_task") continue
                val args = call.objectArgs()
                require(args.keys().asSequence().all { it in taskFields || it in creationMetadata })
                val values = args.only(*taskFields.toTypedArray())
                val after = candidateFields(JSONObject(),values,JSONArray())
                views.put(JSONObject().put("tool",call.name).put("before",JSONObject()).put("after",after))
            }
        }
        views.takeIf { it.length()>0 }
    } catch (_: JSONException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: DateTimeException) {
        null
    } catch (_: ArithmeticException) {
        null
    }
}

private val creationMetadata = setOf("question","fieldOrigins","responseTo","explicit")
private val updateMetadata = setOf("interactionId","revision","responseTo","feedback")
private val itemKeys = setOf("proposalId","set","clear","fieldOrigins","clearSourceMessageId")
private val reminderFlags = setOf("startReminder","dueReminder")

private fun JSONObject.positiveId(key: String) = exactLong(key).also { require(it>0) }

private fun JSONObject.selectedTargets(): List<QuestionTarget> {
    val inputs = optJSONArray("currentInputs") ?: return emptyList()
    val selections = (0 until inputs.length()).mapNotNull { i ->
        val event=inputs.optJSONObject(i)?.optJSONObject("event") ?: return@mapNotNull null
        if (event.opt("type")=="option_selected") QuestionTarget.read(event).takeIf { it.isNotEmpty() } else null
    }
    val first = selections.firstOrNull() ?: return emptyList()
    require(selections.all { it.toSet()==first.toSet() })
    return first
}

private fun JSONObject.projectChanges(args: JSONObject, views: JSONArray) {
    val card = args.positiveId("interactionId")
    val revision = args.positiveId("revision")
    require(revision<=Int.MAX_VALUE.toLong())
    val reference = if (has("activeReference")) getJSONObject("activeReference") else null
    if (reference!=null) require(opt("referenceCurrent")==true && reference.positiveId("id")==card &&
        reference.positiveId("revision")==revision)
    val rows = getJSONArray("recentSubjects")
    val subjects = List(rows.length()) { rows.getJSONObject(it) }
    val items = if (args.has("changes")) {
        require(args.keys().asSequence().all { it in updateMetadata || it=="changes" })
        args.getJSONArray("changes")
    } else {
        require(args.keys().asSequence().all { it in updateMetadata || it in itemKeys })
        JSONArray().put(args.only(*itemKeys.toTypedArray()))
    }
    require(items.length() in 1..50)
    val field = reference?.opt("field") as? String
    if (field!=null) require(items.length()==1)
    val seen = mutableSetOf<Long>()
    repeat(items.length()) { index ->
        val patch = items.getJSONObject(index)
        require(patch.keys().asSequence().all { it in itemKeys })
        val id = patch.positiveId("proposalId")
        require(seen.add(id))
        val row = requireNotNull(subjects.singleOrNull { it.positiveId("proposalId")==id })
        require(row.positiveId("interactionId")==card && row.positiveId("revision")==revision &&
            row.opt("status")=="placed" && row.opt("decision")=="pending" &&
            row.opt("saved")!=true && row.opt("executed")!=true)
        if (reference!=null) {
            require(reference.positiveId("messageId")==row.positiveId("messageId"))
            if (reference.has("item")) require(reference.positiveId("item")==id)
        }
        if (row.opt("kind")!="task") return@repeat
        require(row.optString("operation") in setOf("propose_task","propose_edit"))
        val before = row.getJSONObject("fields").only(*taskFields.toTypedArray())
        require((before.opt("title") as? String)?.isNotBlank()==true)
        if (before.has("reminderPlan")) reminderFlags.forEach { before.remove(it) }
        val set = if (patch.has("set")) patch.getJSONObject("set") else JSONObject()
        val clear = if (patch.has("clear")) patch.getJSONArray("clear") else JSONArray()
        val after = candidateFields(before,set,clear,field)
        views.put(JSONObject().put("tool","update_proposal").put("interactionId",card)
            .put("revision",revision).put("proposalId",id).put("before",before).put("after",after))
    }
    val selected = selectedTargets()
    if (selected.isNotEmpty()) require(selected.all { it.interactionId==card && it.revision.toLong()==revision } &&
        selected.map { it.proposalId }.toSet()==seen)
}

private fun candidateFields(before: JSONObject, set: JSONObject, clear: JSONArray, reference: String?=null): JSONObject {
    val after = JSONObject(before.toString())
    val keys = mutableSetOf<String>()
    for (field in set.keys()) {
        require(field in taskFields && keys.add(field))
        val value = set.get(field)
        when (field) {
            in reminderFlags -> require(value is Boolean)
            "reminderPlan" -> reminderToolValue(value)
            else -> require(value is String && (before.length()==0 || value.isNotBlank()))
        }
        after.put(field,when {
            field=="reminderPlan" -> JSONObject(value.toString())
            value is String -> value.trim()
            else -> value
        })
    }
    repeat(clear.length()) { index ->
        val field = clear.get(index)
        require(field is String && field in taskFields && keys.add(field))
        when (field) {
            in reminderFlags -> after.put(field,false)
            "reminderPlan" -> after.put(field,JSONObject().put("items",JSONArray()))
            else -> after.remove(field)
        }
    }
    require(keys.isNotEmpty() && (after.opt("title") as? String)?.isNotBlank()==true)
    if (reference!=null) require(reference in keys && keys.all {
        it==reference || reference.endsWith("Time") && it==reference.removeSuffix("Time")+"Date"
    })
    requireReminderChoice(keys)
    after.prepareTaskEdit(before,keys,emptyMap())
    for (edge in listOf("start","due")) {
        val date = edge+"Date"
        val time = edge+"Time"
        val flag = edge+"Reminder"
        if (date in keys && after.optString(date).isBlank() && time !in keys) after.remove(time)
        if (flag !in keys && after.hasEdge(edge)!=before.hasEdge(edge)) after.remove(flag)
    }
    after.projectPlan(keys)
    TaskDetailsInput(after.getString("title"),after.optString("note"),
        after.optString("startDate"),after.optString("startTime"),after.optString("dueDate"),after.optString("dueTime"),
        after.optBoolean("startReminder"),after.optBoolean("dueReminder"),after.optString("repeatRule").ifBlank { null },
        reminderPlan=after.optJSONObject("reminderPlan")?.toString()).validated()
    return after
}

private fun JSONObject.hasEdge(edge: String) = optString(edge+"Date").isNotBlank() ||
    edge=="due" && optString("repeatRule").isNotBlank()

/** 保留已知固定时刻和有符号分钟。完整方案替换旧开关，移除端点时只去掉失去依据的相对提醒。 */
private fun JSONObject.projectPlan(keys: Set<String>) {
    if (!has("reminderPlan")) return
    val plan = getJSONObject("reminderPlan")
    if ("reminderPlan" !in keys) {
        val items = plan.getJSONArray("items")
        val kept = JSONArray()
        repeat(items.length()) { index ->
            val point = items.getJSONObject(index)
            val edge = point.getString("anchor")
            val flag = edge+"Reminder"
            if (edge=="fixed" || hasEdge(edge) && (flag !in keys || getBoolean(flag))) kept.put(point)
        }
        for (edge in listOf("start","due")) {
            val flag = edge+"Reminder"
            if (flag in keys && getBoolean(flag) && (0 until kept.length()).none {
                val point = kept.getJSONObject(it)
                point.optString("anchor")==edge && point.optInt("minutes")==0
            }) kept.put(JSONObject().put("anchor",edge).put("minutes",0))
        }
        if (items.length()>0 && kept.length()==0) put("reminderPlan",JSONObject().put("items",kept))
        else plan.put("items",kept)
    }
    reminderFlags.forEach { remove(it) }
}
