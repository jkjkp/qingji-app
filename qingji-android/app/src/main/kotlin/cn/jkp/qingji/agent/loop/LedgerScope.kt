package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.ToolCall
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** 核实和金额汇总共享时间与筛选语义。用实际工具回显的查询条件核对用户指定的范围。 */
internal class LedgerScope(private val tools: ToolRegistry, private val today: LocalDate) {
    val allHistory = Regex("所有|全部|全[部量]?历史|历来|每(?:一)?(?:条|笔)|整个账本|所有月份|所有时间")
    val timeReference = Regex("年|月|周|星期|季度|今天|昨天|前天|最近|过去|近\\d|\\d[./-]\\d")

    suspend fun covers(text: String, actual: JSONObject): Boolean {
        val period=explicitPeriod(text)
        val all=allHistory.containsMatchIn(text) && (!timeReference.containsMatchIn(text) || "所有月份" in text)
        if (period!=null && listOf("start","end").any { period.getString(it)!=actual.optString(it) }) return false
        if (all && actual.optString("scope")!="all") return false
        if (!all && timeReference.containsMatchIn(text) && actual.has("scope")) return false
        val expected=JSONObject()
        if (!applyFilters(text,expected)) return false
        if (expected.has("category") && expected.getString("category")!=actual.optString("category")) return false
        if (expected.has("keyword") && expected.getString("keyword")!=actual.optString("keyword")) return false
        if (expected.optBoolean("refund_only")!=actual.optBoolean("refund_only")) return false
        if (period!=null || all) {
            if (listOf("keyword","category","exact_title","id").any {
                    actual.has(it) && !text.contains(actual.optString(it))
                }) return false
            if (actual.has("missing_title") && "标题" !in text) return false
            val type=actual.optString("type","all")
            if (type!="all" && type!=expected.optString("type")) return false
        }
        return true
    }

    /** 不能把带筛选的核实悄悄扩大到整本账。类别必须来自实际类别表。 */
    suspend fun applyFilters(text: String,query: JSONObject): Boolean {
        if (Regex("除了|排除|不含|大于|小于|超过|低于|高于|最后[一两0-9]+笔").containsMatchIn(text)) return false
        if ("支出" in text && "收入" !in text) query.put("type","expense")
        if ("收入" in text && "支出" !in text) query.put("type","income")
        if ("退款" in text) query.put("refund_only","true")
        val labelled = Regex("类别|分类|类的?(账|支出|收入|消费)").containsMatchIn(text)
        val implicit = Regex("账[目单本]|消费|支出|收入").containsMatchIn(text) &&
            !Regex("关键词|包含|「|“").containsMatchIn(text)
        if (labelled || implicit) {
            val names = try {
                tools.prepare(ToolCall("scope","query_labels","""{"kind":"category_names"}"""))
                    .run().optJSONArray("names")
            } catch (e:CancellationException) { throw e } catch (_:Exception) { null } ?: return false
            val matches=(0 until names.length()).map { names.getString(it) }.filter { it in text }
            // “某某账目”允许省略“分类”。多种类别、重叠名称、排除条件不能退化为全量查询。
            if (labelled || matches.any {
                    Regex(Regex.escape(it)+"的?(账[目单本]|消费|支出|收入)").containsMatchIn(text)
                }) {
                val hit=matches.singleOrNull() ?: return false
                query.put("category",hit)
            }
        }
        if ("包含" in text || "关键词" in text) {
            val word=Regex("""[「“"]([^」”"]+)[」”"]""").findAll(text).singleOrNull()?.groupValues?.get(1)
                ?: query.opt("keyword") as? String ?: return false
            query.put("keyword",word)
        }
        return true
    }

    fun explicitPeriod(text: String): JSONObject? {
        fun dates(a: LocalDate, b: LocalDate=a) = JSONObject().put("start",a.toString()).put("end",b.toString())
        val iso = Regex("""\d{4}-\d{2}-\d{2}""").findAll(text).map { it.value }.toList()
        if (iso.size in 1..2) return runCatching { dates(LocalDate.parse(iso.first()),LocalDate.parse(iso.last())) }.getOrNull()
        val recent=Regex("""(?:最近|过去|近)([0-9]+|[一二两三四五六七八九十])天""").find(text)
        if (recent!=null && !Regex("之前|之后|以来|月|年|周|至|到").containsMatchIn(text)) {
            val value=recent.groupValues[1].replace('两','二')
            val days=value.toIntOrNull() ?: ("一二三四五六七八九十".indexOf(value)+1)
            if (days in 1..3650) return dates(today.minusDays(days-1L),today)
        }
        if (Regex("到|至|以来|最近|过去|之前|之后|上半|下半").containsMatchIn(text)) return null
        if ("今天" in text) return dates(today)
        if ("昨天" in text) return dates(today.minusDays(1))
        if ("本月" in text || "这个月" in text) return month(today)
        if ("上月" in text || "上个月" in text) return month(today.minusMonths(1))
        val match=Regex("""(?:(\d{4})年)?(\d{1,2})月(?:(\d{1,2})[日号])?""").findAll(text).singleOrNull() ?: return null
        val (year,m,d)=match.destructured
        return runCatching {
            val date=LocalDate.of(year.toIntOrNull() ?: today.year,m.toInt(),d.toIntOrNull() ?: 1)
            if (d.isBlank()) month(date) else dates(date)
        }.getOrNull()
    }

    private fun month(day: LocalDate) = JSONObject().put("start",day.withDayOfMonth(1).toString())
        .put("end",day.withDayOfMonth(day.lengthOfMonth()).toString())
}
