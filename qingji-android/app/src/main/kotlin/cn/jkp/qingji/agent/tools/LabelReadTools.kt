package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.ledger.LedgerRepository
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

internal fun labelReadTool(ledger: LedgerRepository, ideas: IdeaRepository?): Tool =
object : ReadTool(
    "query_labels",
    "查询账目类别或想法标签：名称、是否已隐藏（软删除）、被多少条现有记录引用。新增、改名或删除类别或标签前先查现状；kind 可选 category（账目类别）或 tag（想法标签），不传返回两类。只需账目类别名时用 category_names。",
    listOf("kind"),
) {
    override fun validate(args: JSONObject) {
        super.validate(args)
        require(!args.has("kind") || args.getString("kind") in listOf("category","category_names","tag"))
    }
    override suspend fun execute(args: JSONObject): JSONObject {
        val kind = args.optString("kind")
        val out = JSONObject()
        if (kind == "category_names") return out.put("names",
            JSONArray(ledger.observeCategories().first().map { it.name }))
        if (kind.isBlank() || kind == "category") out.put("categories", JSONArray(
            ledger.observeCategories().first().map {
                JSONObject().put("id",it.id).put("version",it.updateTime).put("name", it.name).put("hidden", it.isDeleted).put("usage", ledger.categoryUsage(it.id))
            },
        ))
        if (kind.isBlank() || kind == "tag") {
            val repo = requireNotNull(ideas) { "想法数据不可用" }
            out.put("tags", JSONArray(repo.observeTags().first().map {
                JSONObject().put("id",it.id).put("version",it.updateTime).put("name", it.name).put("hidden", it.isDeleted).put("usage", repo.tagUsage(it.id))
            }))
        }
        return out
    }
}
