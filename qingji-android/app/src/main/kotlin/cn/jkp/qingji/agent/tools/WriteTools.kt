package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.domain.ledger.parseAmountFen
import org.json.*
import java.time.*

private val taskFields = listOf("title","note","startDate","startTime","dueDate","dueTime","startReminder","dueReminder","reminderPlan","repeatRule")
private val entryFields = listOf("amount","category","type","refund","title","note","occurred") + cn.jkp.qingji.domain.ledger.fxInputs
private val ideaFields = listOf("content","title","occurred","tags")
private val fields = mapOf("task" to taskFields,"entry" to entryFields,"idea" to ideaFields)
private val bools = setOf("startReminder","dueReminder","refund","explicit","undone")

fun writeTools(): List<Tool> = listOf(
    WriteTool("task","新建待办。日期 YYYY-MM-DD，时刻 HH:mm。最早可办用 startDate/startTime，最迟完成用 dueDate/dueTime，可同时填写。不要擅自给时间下限添加偏移或截止。提醒用 reminderPlan，模糊先问，别写备注；新建只给提醒时刻且无起止时写为截止。未指定时省略。repeatRule 格式 DAILY|首次日期|日号列表|时刻列表|结束日期|配额，列表用英文逗号，空项保留。周期还可 WEEKLY/MONTHLY/YEARLY。",taskFields,listOf("title")),
    WriteTool("entry","人民币记账用 amount 元字符串。外币改传 currency(ISO) 和 originalAmount，自动查汇率，不传 amount。仅用户明确指定才传 exchangeRate 或 actualCny 之一。type 为 expense 或 income，category 是现有类别名称。title 是简短收支事项，note 仅放店名、地点、同行人等补充信息，均可省略。",entryFields,listOf("type","category")),
    WriteTool("idea","记录想法，title 为可选简短标题，tags 可选，逗号分隔。",ideaFields,listOf("content")),
    WriteTool("edit","按查询得到的 kind(task/entry/idea) 和正整数 id 修改，仅传变动字段；推迟待办时只传 postponeTo（新的开始日 YYYY-MM-DD，无开始则为新截止日）和可选 postponeTime（HH:mm），本地保留跨度。仅修改截止才传 dueDate、dueTime。",listOf("kind","id","postponeTo","postponeTime")+fields.values.flatten(),listOf("kind","id")),
    WriteTool("complete","完成或取消完成待办，id 为待办标识，undone=true 表示改回未完成；多时刻必须用 slot 指定 YYYY-MM-DD HH:mm。",listOf("id","slot","undone"),listOf("id")),
    WriteTool("delete","按查询得到的 kind(task/entry/idea) 和 id 删除。",listOf("kind","id"),listOf("kind","id")),
    LabelTool(),
)

/** 类别与想法标签的增删改：按名称定位，删除与改名恒需确认，名称唯一由执行层校验。 */
private class LabelTool : Tool {
    override val label = "propose_label"
    override val description = "新增、改名或删除账目类别或想法标签。kind 为 category（账目类别）或 tag（想法标签）；action 为 create、rename 或 delete；name 是现有或要新增的名称，rename 必须同时给 newName。改名会让历史账目或想法同步显示新名称；删除只从新增选择中隐藏，历史保留，重新添加同名可恢复。仅在用户明确要求时操作；create 信息明确才传 explicit=true，提交须等本地结果。"
    private val keys = setOf("kind","action","name","newName","explicit")
    override val schema = JSONObject().put("type","object").put("additionalProperties",false)
        .put("required",JSONArray(listOf("kind","action","name"))).put("properties",JSONObject().apply {
            put("kind",JSONObject().put("type","string").put("enum",JSONArray(listOf("category","tag"))))
            put("action",JSONObject().put("type","string").put("enum",JSONArray(listOf("create","rename","delete"))))
            put("name",JSONObject().put("type","string"))
            put("newName",JSONObject().put("type","string"))
            put("explicit",JSONObject().put("type","boolean"))
        })

    override fun validate(args: JSONObject) {
        require(args.keys().asSequence().all { it in keys })
        val kind = args.getString("kind")
        val action = args.getString("action")
        val name = args.getString("name")
        require(kind in listOf("category","tag"))
        require(action in listOf("create","rename","delete"))
        require(name.isNotBlank())
        if (args.has("newName")) require(args.get("newName") is String)
        if (action == "rename") require(args.getString("newName").isNotBlank())
        else require(!args.has("newName"))
        if (args.has("explicit")) require(args.get("explicit") is Boolean)
    }

    override suspend fun execute(args: JSONObject): JSONObject = JSONObject().put("draft",args)
}

private class WriteTool(private val action: String, hint: String, private val keys: List<String>, private val required: List<String>) : Tool {
    override val label = if (action == "complete") "complete_task" else "propose_$action"
    override val description = hint + " occurred 为本地 YYYY-MM-DDTHH:mm。仅在用户明确要求且信息完整时 explicit=true。提交须等本地结果。"
    override val schema = JSONObject().put("type","object").put("additionalProperties",false)
        .put("required",JSONArray(required)).put("properties",JSONObject().apply {
            (keys+"explicit").forEach {
                put(it,if (it=="reminderPlan") reminderSchema() else JSONObject().put("type",when(it) { "id" -> "integer"; in bools -> "boolean"; else -> "string" }))
            }
        })

    override fun validate(args: JSONObject) {
        val kind = args.optString("kind",action)
        val allowed = when {
            action == "complete" -> keys
            action == "edit" && kind == "task" && args.has("postponeTo") -> {
                LocalDate.parse(args.getString("postponeTo"))
                if (args.has("postponeTime")) LocalTime.parse(args.getString("postponeTime"))
                listOf("postponeTo", "postponeTime")
            }
            else -> requireNotNull(fields[kind])
        }
        require(required.all(args::has))
        args.keys().forEach { field ->
            require(field == "explicit" || field in keys && (field in allowed || field in listOf("kind","id")))
            val v = args.get(field)
            when (field) {
                "id" -> require((v is Long || v is Int) && args.getLong(field) > 0)
                in bools -> require(v is Boolean)
                "reminderPlan" -> reminderToolValue(v)
                else -> require(v is String)
            }
        }
        if (action == "edit") require(allowed.any(args::has))
        if (kind == "entry" && action == "entry") {
            if (args.has("currency")) {
                require(!args.has("amount"))
                cn.jkp.qingji.domain.ledger.originalValue(args.getString("currency"),args.getString("originalAmount"))
            } else {
                require(args.has("amount") && cn.jkp.qingji.domain.ledger.fxInputs.none(args::has))
                require(cn.jkp.qingji.domain.ledger.foreignUnits(args.optString("note")+" "+args.optString("title")).isEmpty())
            }
        }
        if (args.has("amount")) parseAmountFen(args.getString("amount"))
        if (args.has("type")) require(args.getString("type") in listOf("expense","income"))
        if (args.has("occurred")) LocalDateTime.parse(args.getString("occurred"))
        if (kind == "task" && args.has("title")) require(args.getString("title").isNotBlank())
        for (field in listOf("content","category")) if (args.has(field)) require(args.getString(field).isNotBlank())
    }
    // 工具协议使用结构化对象，待审快照和数据库统一保存校验后的文本。
    override suspend fun execute(args: JSONObject): JSONObject {
        val draft = JSONObject(args.toString())
        if (draft.has("reminderPlan")) draft.put("reminderPlan",reminderToolValue(draft.get("reminderPlan")))
        return JSONObject().put("draft",draft)
    }
}
