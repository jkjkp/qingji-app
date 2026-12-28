package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.agent.transport.ToolCall
import org.json.*
import java.time.DateTimeException

interface Tool {
    val label: String
    val description: String
    val schema: JSONObject
    fun validate(args: JSONObject)
    suspend fun execute(args: JSONObject): JSONObject
}

sealed interface Prepared {
    suspend fun run(): JSONObject
    class Error(private val message: String) : Prepared {
        override suspend fun run(): JSONObject = JSONObject().put("error", message)
    }
    class Ready(private val tool: Tool, private val args: JSONObject) : Prepared {
        override suspend fun run(): JSONObject = tool.execute(args)
    }
}

class ToolRegistry(tools: List<Tool>) {
    private val byName = tools.associateBy { it.label }
    init { require(byName.size == tools.size) }

    fun definitions() = JSONArray(byName.values.map {
        JSONObject().put("type", "function").put("function", JSONObject()
            .put("name", it.label).put("description", it.description).put("parameters", it.schema))
    })

    fun prepare(call: ToolCall): Prepared {
        val tool = byName[call.name] ?: return Prepared.Error("未知工具")
        val bad = Prepared.Error("参数无效，请核对字段、日期与分页句柄")
        return try {
            val parser = JSONTokener(call.arguments)
            val args = parser.nextValue() as? JSONObject ?: return bad
            if (parser.nextClean() != 0.toChar()) return bad
            tool.validate(args)
            Prepared.Ready(tool, args)
        } catch (_: JSONException) { bad }
        catch (_: IllegalArgumentException) { bad }
        catch (_: DateTimeException) { bad }
    }
}
