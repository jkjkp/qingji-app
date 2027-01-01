package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.draftFields
import cn.jkp.qingji.data.conversation.draftFlags
import cn.jkp.qingji.data.conversation.taskFields
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

private fun field(type: String) = JSONObject().put("type",type)
private fun strings(vararg values: String) = field("string").put("enum",JSONArray(values.toList()))
private fun fields(required: List<String>, vararg specs: Pair<String,JSONObject>) =
    field("object").put("properties",JSONObject().apply { specs.forEach { put(it.first,it.second) } })
        .put("additionalProperties",false).put("required",JSONArray(required))
private fun definition(name: String, description: String, params: JSONObject) =
    JSONObject().put("type","function").put("function",JSONObject().put("name",name)
        .put("description",description).put("parameters",params))

internal fun ToolCall.objectArgs(): JSONObject {
    val reader = JSONTokener(arguments)
    val args = requireNotNull(reader.nextValue() as? JSONObject)
    require(reader.nextClean()==0.toChar())
    return args
}

internal fun JSONArray.functionNames() = (0 until length()).map {
    getJSONObject(it).getJSONObject("function").getString("name")
}.toSet()

internal fun JSONArray.extend(other: JSONArray) = apply { repeat(other.length()) { put(other.get(it)) } }

private fun requires(key: String) = JSONObject().put("required",JSONArray().put(key))

/** 仅模型自行建议的值可不引用消息。用户原话和继承的条件均须能回到可见用户消息。 */
private fun fieldOrigins(): JSONObject {
    val fact = fields(listOf("source"),"source" to strings("user","context","model"),
        "messageId" to field("integer").put("minimum",1))
    val suggestion = JSONObject().put("properties",JSONObject().put("source",JSONObject().put("enum",JSONArray().put("model"))))
    fact.put("anyOf",JSONArray().put(requires("messageId")).put(suggestion))
    return field("object").put("additionalProperties",fact)
}

/** 列出所有可编辑键，包括原卡尚未设置的字段。具体项目允许修改的子集由仓库复核。 */
private fun proposalPatch(origins: JSONObject, typed: List<Long>): JSONObject {
    val editable = JSONObject()
    for (key in draftFields.values.flatten().distinct()) {
        editable.put(key,field(when (key) {
            in draftFlags -> "boolean"
            "reminderPlan" -> "object"
            else -> "string"
        }))
    }
    val set = field("object").put("properties",editable).put("additionalProperties",false)
        .put("minProperties",1).put("description","可补原先缺少的字段。仅传变化值，不传 null 或空串。")
    val clear = field("array").put("items",strings(*(taskFields + "tags").toTypedArray()))
        .put("minItems",1).put("uniqueItems",true)
    return fields(listOf("proposalId"),
        "proposalId" to field("integer").put("minimum",1),
        "set" to set,"clear" to clear,"fieldOrigins" to origins)
        .put("anyOf",JSONArray().put(requires("set")).put(requires("clear")))
        .put("description","一个 proposalId 只列一次。set 和 clear 可并用，不能重叠。clear 用同项 clearSourceMessageId，fieldOrigins 只列 set 的来源。")
        .also { item ->
            if (typed.isNotEmpty()) {
                item.put("dependentRequired",JSONObject().put("clear",JSONArray().put("clearSourceMessageId"))
                    .put("clearSourceMessageId",JSONArray().put("clear")))
                item.getJSONObject("properties").put("clearSourceMessageId",
                    field("integer").put("enum",JSONArray(typed)).put("description","本轮纠正消息 ID，适用于同项全部 clear 键。"))
            }
        }
}

/** 声明只取决于实际工具及能力。协议元数据在进入既有业务工具之前拆出。 */
internal suspend fun conversationTools(tools: ToolRegistry, memory: TurnContext, actions: Boolean): JSONArray {
    val open = if (actions) memory.openInteractions() else OpenInteractions(false,false)
    val number = field("integer")
    val string = field("string")
    val origins = fieldOrigins()
    val relation = fields(listOf("interactionId","revision","status"),"interactionId" to number,
        "revision" to number,"status" to strings("answered","skipped","superseded"),
        "sourceMessageId" to number)
        .put("description","仅关联 recentQuestions 待答问题。多条输入须指明答复的 sourceMessageId。")
    val out = JSONArray()
    val base = JSONArray(tools.definitions().toString())
    repeat(base.length()) {
        val tool = base.getJSONObject(it)
        val fn = tool.getJSONObject("function")
        val name = fn.getString("name")
        if (name=="ask_user") return@repeat
        if (name.startsWith("propose_") || name=="complete_task") {
            if (!actions) return@repeat
            if (name=="propose_task") fn.put("description",TASK_UNIT+" "+fn.getString("description"))
            val params = fn.getJSONObject("parameters")
            // 所有写操作共用系统提示里的确认规则，避免每个工具重复附一段说明。
            params.getJSONObject("properties").put("fieldOrigins",origins).put("question",string)
            if (name in setOf("propose_edit","propose_delete","complete_task","propose_label")) {
                params.getJSONObject("properties").put("expectedVersion",number)
                if (name!="propose_label") params.getJSONArray("required").put("expectedVersion")
            }
        }
        out.put(tool)
    }
    out.extend(memory.tools.definitions())
    out.put(definition("calculate_time","从原消息日期、指定日期或时刻按日、分钟偏移，返回本地日期和时刻。",
        fields(listOf("messageId"),"messageId" to number,"date" to string,"time" to string,
            "days" to number,"minutes" to number)))
    if (actions) {
        val targets = fields(listOf("interactionId","revision","proposalId"),"interactionId" to number,
            "revision" to number,"proposalId" to number)
        val option = fields(listOf("id","label","value"),"id" to string,"label" to string,"value" to string,
            "action" to strings("select","enter_amount"),"category_id" to number,"amount" to string,
            "targets" to field("array").put("items",targets))
        // 已有问答时让模型明确选择依据。新话题可以只选当次消息，不默认继承前一个问题。
        val required = if (open.priorQuestion && open.typed.isNotEmpty()) listOf("question","basisMessageIds")
            else listOf("question")
        val question = fields(required,"question" to string,"display" to field("object"),
            "basisMessageIds" to field("array").put("items",field("integer").put("minimum",1))
                .put("minItems",1).put("maxItems",8).put("uniqueItems",true)
                .put("description","重提或补充时列出最初说明对象和条件的用户消息 ID 及本次 ID。新话题只列本次。不授予权限。"),
            "options" to field("array").put("items",option).put("minItems",2).put("maxItems",4))
        if (open.proposal) question.getJSONObject("properties").put("chooseFromInteractionId",
            field("integer").put("minimum",1).put("description",
                "澄清同卡 2 至 3 项同类未保存内容要改哪项时，只填 recentSubjects 的 interactionId。自动列出各项和全部，勿传 options。"))
        out.put(definition("ask_user","仅澄清必要条件。日期等可在卡上编辑的可选值不问。可附 2 到 4 个选项及展示组件，其他金额用 enter_amount。",question))
        // 只向模型声明一种补丁结构。读取旧调用仍接受历史单项格式。
        if (open.proposal) {
            out.put(definition("show_proposal","重发、找不到、要求查看或重述同一笔时展示原卡，不改变内容。",
                fields(listOf("interactionId","revision"),"interactionId" to number,"revision" to number)))
            if (memory.canConfirm) out.put(definition("confirm_proposal","仅明确同意执行已审阅版本，范围必须与该卡 reviewSelected=true 一致。确认重发用 show_proposal。",
                fields(listOf("interactionId","revision","proposalIds"),"interactionId" to number,"revision" to number,
                    "proposalIds" to field("array").put("items",number).put("minItems",1).put("maxItems",50))))
        }
        if (open.proposal) out.put(definition("update_proposal","只在原卡修改未保存内容，单项也放在 changes 数组。只选 recentSubjects 同卡同版本的明确对象。",
            fields(listOf("interactionId","revision","changes"),"interactionId" to number,"revision" to number,
                "changes" to field("array").put("items",proposalPatch(origins,open.typed)).put("minItems",1).put("maxItems",50),
                "feedback" to string)))
        if (open.proposal) out.put(definition("cancel_proposal","取消明确指定的未提交操作，保留原卡和上下文。",
            fields(listOf("interactionId","revision"),"interactionId" to number,"revision" to number,
                "continueAfter" to field("boolean").put("description","用户明确放弃旧操作且同句话另有请求时为 true，取消后继续该请求。"),
                "feedback" to string)))
        if (open.question) out.put(definition("resolve_question","用户仅回答、跳过或放弃了原问题，记录与原问题的关系后继续处理。",
            relation))
    }
    repeat(out.length()) {
        val fn = out.getJSONObject(it).getJSONObject("function")
        if (fn.getString("name")!="resolve_question" && open.question)
            fn.getJSONObject("parameters").getJSONObject("properties").put("responseTo",relation)
    }
    return out
}

/** 小窗口保留参数名和容易混淆的枚举。避免按字符截断长说明，丢掉日期、单位或适用对象。 */
private fun shortUsage(name: String, original: String): String = when (name) {
    "query_tasks" -> "查待办。date_field=due/start/completed。重复打卡按次用 occurrence，需 start 和 end，限31天，不混 section，无整项版本。"
    "query_ideas" -> "查想法。"
    "query_ledger" -> "查账。start/end 或 scope=all。want=total/category_share/trend/title_audit。"
    "query_labels" -> "查类别和标签。kind=category/tag。"
    "query_overview" -> "区间综合复盘。"
    "search" -> "跨域搜索。kind=TODO/LEDGER/IDEA/ALL。"
    SEARCH_HISTORY -> "本会话历史原话、问题、提案。"
    GET_HISTORY -> "messageId 或 subject 二选一。nextFacts 原样续读。"
    "lunar_calendar" -> "农历必查。date公历；反查year农历年(省略找下次)、month、days逗分。repeat=year/month(每月month=0)，times逗分，leap=REGULAR/LEAP/BOTH/PREFER_LEAP。沿用返回repeatRule。"
    "calculate_time" -> "按用户消息日期或给定时间偏移。"
    "propose_task" -> "新增待办，YYYY-MM-DD 和 HH:mm。"
    "propose_entry" -> "记账，amount 人民币元，外币用 currency 和 originalAmount。type=income/expense。"
    "propose_idea" -> "记想法，标题可选，标签逗号分隔。"
    "propose_label" -> "管理类别或标签。"
    "propose_edit" -> "修改已存记录，kind=task/entry/idea。"
    "propose_delete" -> "删除已存记录，kind=task/entry/idea。"
    "complete_task" -> "完成待办，undone=true 撤销完成。"
    "ask_user" -> "只问必要条件。其他金额用 enter_amount。"
    "update_proposal" -> "按原卡版本修订。"
    "cancel_proposal" -> "撤去未保存的操作。"
    "resolve_question" -> "关联待答问题。"
    else -> original
}

/** 小窗口按能力降级，全部业务工具仍可见。只省去重复的字段说明和富文本展示。 */
internal fun JSONArray.compactDefinitions(): JSONArray {
    val compact = JSONArray(toString())
    for (index in 0 until compact.length()) {
        val fn = compact.getJSONObject(index).getJSONObject("function")
        val name = fn.getString("name")
        fn.put("description",shortUsage(name,fn.getString("description")))
        val params = fn.getJSONObject("parameters")
        if (params.optJSONArray("required")?.length()==0) params.remove("required")
        val properties = params.getJSONObject("properties")
        // 独立的 resolve_question 仍有完整的引用格式，补充字段由系统提示描述。
        properties.remove("responseTo")
        // 任务新增和原卡修改各自保留完整来源条件，尤其是清空和改手工值所需的消息编号。
        if (name=="propose_task") {
            properties.optJSONObject("reminderPlan")?.remove("description")
        } else {
            if (properties.has("fieldOrigins")) properties.put("fieldOrigins",field("object"))
            if (properties.has("reminderPlan")) properties.put("reminderPlan",field("object"))
        }
        properties.remove("display")
        properties.optJSONObject("chooseFromInteractionId")?.put("description","同卡多项澄清，不传 options。")
        properties.optJSONObject("basisMessageIds")?.put("description","已有事项的用户原话编号。")
        properties.optJSONObject("continueAfter")?.put("description","取消后继续本次新请求。")
        properties.optJSONObject("changes")?.getJSONObject("items")?.let { item ->
            item.put("description","同项可同时 set 和 clear 不同字段。")
            item.getJSONObject("properties").getJSONObject("set").remove("description")
        }
    }
    return compact
}
