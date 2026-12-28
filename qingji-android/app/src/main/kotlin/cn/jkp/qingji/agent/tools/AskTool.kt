package cn.jkp.qingji.agent.tools

import org.json.JSONArray
import org.json.JSONObject

/**
 * 提问工具。让模型用工具而不是正文 JSON 提出选择题：
 * 选项天然结构化、可本地校验，也一定会渲染成选择卡，不会退化成普通文字列表。
 * 真正的等待与回答由交互层处理，[execute] 不会在等待时被调用。
 */
fun askTool() = object : Tool {
    override val label = "ask_user"
    override val description =
        "向用户提出一个选择题并给出 2 到 4 个选项。缺少必要信息时用它提问，问一次只问一件事；" +
            "用户回答后会收到 {\"status\":\"answered\",\"answer\":...} 的工具结果，然后必须继续执行。"
    override val schema = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject()
            .put("question", JSONObject().put("type", "string").put("description", "问题，只问一件事"))
            .put("options", JSONObject().put("type", "array").put("minItems", 2).put("maxItems", 4)
                .put("description", "选项文案，2 到 4 个")
                .put("items", JSONObject().put("type", "string"))))
        .put("required", JSONArray().put("question").put("options"))
        .put("additionalProperties", false)

    override fun validate(args: JSONObject) {
        require(args.optString("question").trim().isNotEmpty()) { "问题不能为空" }
        val options = requireNotNull(args.optJSONArray("options")) { "缺少选项" }
        require(options.length() in 2..4) { "选项需 2 到 4 个" }
        (0 until options.length()).forEachIndexed { index, _ ->
            require(options.optString(index).isNotBlank()) { "选项不能为空" }
        }
    }

    override suspend fun execute(args: JSONObject): JSONObject = JSONObject().put("status", "waiting_user")
}
