package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.data.idea.IdeaRepository
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

internal fun ideaReadTool(ideas: IdeaRepository, zone: ZoneId): Tool =
object : ReadTool(
    "query_ideas",
    "查询想法与灵感记录。支持按日期范围 start/end（YYYY-MM-DD，含首尾）、标签名 tag 或关键词 keyword 筛选。查想法或笔记时使用；不要用于查待办或账单。",
    listOf("start", "end", "tag", "keyword"),
) {
    override fun validate(args: JSONObject) {
        super.validate(args)
        optionalWindow(args)
    }

    override suspend fun execute(args: JSONObject): JSONObject {
        val (start, end) = optionalWindow(args)
        val tag = args.optString("tag").trim()
        val keyword = args.optString("keyword").trim()
        val rows = ideas.observeIdeas(keyword).first().asSequence().filter { item ->
            val date = epochDate(item.idea.occurredTime, zone)
            (start == null || !date.isBefore(start)) &&
                (end == null || !date.isAfter(end)) &&
                (tag.isEmpty() || item.tags.any { it.name.equals(tag, ignoreCase = true) })
        }.drop(offset(args)).take(LIMIT + 1).map { item ->
            row("IDEA", item.idea.id, item.idea.title ?: item.idea.content.take(40))
                .put("version",item.idea.updateTime).put("content", item.idea.content)
                .apply { item.idea.title?.let { put("title", it) } }
                .put("occurred_date", epochDate(item.idea.occurredTime, zone).toString())
                .put("tags", JSONArray(item.tags.map { it.name }))
        }.toList()
        return page(args, rows)
    }
}
