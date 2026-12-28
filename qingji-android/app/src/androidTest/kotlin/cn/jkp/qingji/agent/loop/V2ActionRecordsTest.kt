package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.session.OperationRejected
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.domain.interaction.ExecutionStatus
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V2ActionRecordsTest : V2ActionFixture() {
    private suspend fun seedEntry(title: String = "咖啡", note: String = "楼下") =
        ledger.save(null, LedgerInput("expense", false, "18.01", ledger.addCategory("餐饮"), note, now, title))

    private suspend fun seedIdea(content: String = "规划徒步", tag: String = "出行") =
        ideas.save(null, IdeaInput(content, now, emptySet(), listOf(tag)))

    private fun ledgerQuery(vararg fields: Pair<String, Any>) = call("query_ledger", "scope" to "all", *fields)

    @Test fun H001_exactFen() = scenario {
        ledger.addCategory("餐饮")
        commit("餐饮支出一分钱", entry("0.01"))
        assertEquals(1L, entries().single().amountFen)
        assertEquals(1L, read(ledgerQuery()).getLong("expense_fen"))
    }
    @Test fun H002_refund() = scenario {
        ledger.addCategory("餐饮")
        commit("餐费退款三块五", entry("3.5", "refund" to true, type = "income"))
        val saved = entries().single()
        assertTrue(saved.isRefund)
        matches(ledgerQuery("refund_only" to "true"), saved.id)
    }
    @Test fun H003_noNegativeAmount() = scenario {
        ledger.addCategory("餐饮")
        reject("无效的负数支出", entry("-1.00"))
    }
    @Test fun H004_noSilentRounding() = scenario {
        ledger.addCategory("餐饮")
        reject("餐费1.005元", entry("1.005"))
    }
    @Test fun H005_unknownCategory() = scenario {
        ledger.addCategory("交通")
        reject("不存在的餐饮类别", entry("12"))
        assertEquals("交通", categories().single().name)
    }
    @Test fun H006_titleAuditUsesRealTitle() = scenario {
        seedEntry(title = "", note = "仅有备注")
        val audit = read(ledgerQuery("want" to "title_audit"))
        assertEquals(1, audit.getInt("missing"))
        val item = audit.getJSONArray("items").getJSONObject(0)
        assertTrue(item.isNull("title"))
        assertEquals("仅有备注", item.getString("display_name"))
    }
    @Test fun H007_amountChangePreservesText() = scenario {
        val id = seedEntry()
        commit("咖啡改成19.99元", edit(id, "amount" to "19.99", kind = "entry"))
        val saved = ledger.findEntry(id)!!
        assertEquals(1999L, saved.amountFen)
        assertEquals("咖啡", saved.title)
        assertEquals("楼下", saved.note)
    }
    @Test fun H008_moveCategoryAndUndo() = scenario {
        val id = seedEntry()
        val next = ledger.addCategory("其他")
        val changed = commit("咖啡移到其他类", edit(id, "category" to "其他", kind = "entry"))
        assertEquals(next, ledger.findEntry(id)!!.categoryId)
        undo(changed)
        matches(ledgerQuery("category" to "餐饮"), id)
    }
    @Test fun H009_clearJustTitle() = scenario {
        val id = seedEntry()
        commit("清空咖啡的标题", edit(id, "title" to "", kind = "entry"))
        assertNull(ledger.findEntry(id)!!.title)
        assertEquals("楼下", ledger.findEntry(id)!!.note)
    }
    @Test fun H010_occurredDateFilter() = scenario {
        ledger.addCategory("餐饮")
        commit("补记25日23点的餐费", entry("15", "occurred" to "2026-12-25T23:00"))
        val id = entries().single().id
        matches(call("query_ledger", "start" to "2026-12-25", "end" to "2026-12-25"), id)
        matches(call("query_ledger", "start" to "2026-12-26", "end" to "2026-12-26"))
    }

    @Test fun H011_unlabeledIdea() = scenario {
        commit("记下想法：拍短片", idea("拍短片"))
        assertEquals("拍短片", ideaList().single().idea.content)
        assertTrue(tags().isEmpty())
    }
    @Test fun H012_tagDeduplication() = scenario {
        ideas.addTag("创作")
        commit("给短片想法加创作、视频标签", idea("短片", "tags" to "创作, 视频,创作"))
        assertEquals(listOf("创作", "视频").sorted(), ideaList().single().tags.map { it.name }.sorted())
        assertEquals(2, tags().size)
    }
    @Test fun H013_reuseHiddenTag() = scenario {
        val id = ideas.addTag("户外")
        ideas.deleteTag(id)
        commit("记录爬山想法，加户外标签", idea("爬山", "tags" to "户外"))
        assertEquals(id, ideaList().single().tags.single().tagId)
        assertFalse(tags().single().isDeleted)
    }
    @Test fun H014_editContentKeepsTags() = scenario {
        val id = seedIdea()
        commit("把徒步改为骑行", edit(id, "content" to "规划骑行", kind = "idea"))
        val current = ideas.findWithTags(id)!!
        assertEquals("规划骑行", current.idea.content)
        assertEquals("出行", current.tags.single().name)
    }
    @Test fun H015_replaceAssignments() = scenario {
        val id = seedIdea()
        commit("换成周末标签", edit(id, "tags" to "周末", kind = "idea"))
        matches(call("query_ideas", "tag" to "周末"), id)
        matches(call("query_ideas", "tag" to "出行"))
        assertEquals(2, tags().size)
    }
    @Test fun H016_detachOnly() = scenario {
        val id = seedIdea()
        commit("移除想法的所有标签", edit(id, "tags" to "", kind = "idea"))
        assertTrue(ideas.findWithTags(id)!!.tags.isEmpty())
        assertFalse(tags().single().isDeleted)
    }
    @Test fun H017_compoundSearch() = scenario {
        val id = seedIdea()
        seedIdea("规划徒步", "摄影")
        seedIdea("规划露营")
        matches(call("query_ideas", "keyword" to "徒步", "tag" to "出行"), id)
    }
    @Test fun H018_timestampPreservesText() = scenario {
        val id = seedIdea()
        val local = "2026-12-25T17:50"
        commit("想法改到25日17:50", edit(id, "occurred" to local, kind = "idea"))
        val saved = ideas.findWithTags(id)!!.idea
        assertEquals(millis(local), saved.occurredTime)
        assertEquals("规划徒步", saved.content)
    }
    @Test fun H019_emptyContentIsInvalid() = scenario { reject("空想法", idea(" ")) }
    @Test fun H020_deleteAndRestoreAssociations() = scenario {
        val id = seedIdea()
        undo(commit("删除徒步想法", delete(id, "idea")))
        matches(call("query_ideas", "tag" to "出行"), id)
    }

    @Test fun H021_createCategoryWithoutActivity() = scenario {
        val old = db.activityEvents().latest()
        commit("新增类别文具", label("category", "create", " 文具 "))
        assertEquals("文具", categories().single().name)
        assertEquals(old, db.activityEvents().latest())
    }
    @Test fun H022_activeDuplicate() = scenario {
        ledger.addCategory("文具")
        reject("重复添加文具", label("category", "create", "文具"))
    }
    @Test fun H023_restoreHiddenCategory() = scenario {
        val id = ledger.addCategory("旧类")
        ledger.deleteCategory(id)
        commit("重新添加旧类", label("category", "create", "旧类"))
        assertEquals(id, categories().single().id)
        assertFalse(categories().single().isDeleted)
    }
    @Test fun H024_renameRetainsHistoricalId() = scenario {
        val id = seedEntry()
        val initial = entries().single().categoryId
        val result = commit("餐饮改成饮食", label("category", "rename", "餐饮", "newName" to "饮食"))
        assertEquals(1, JSONObject(result.payload).getInt("usage"))
        assertEquals(initial, ledger.findEntry(id)!!.categoryId)
        matches(ledgerQuery("category" to "饮食"), id)
    }
    @Test fun H025_hiddenNameBlocksRename() = scenario {
        ledger.addCategory("汽车")
        ledger.deleteCategory(ledger.addCategory("车"))
        reject("把汽车改为车", label("category", "rename", "汽车", "newName" to "车"))
    }
    @Test fun H026_deleteCategoryKeepsEntries() = scenario {
        val id = seedEntry()
        val removed = commit("删除餐饮类别", label("category", "delete", "餐饮"))
        assertTrue(categories().single().isDeleted)
        assertEquals(removed.targetId, ledger.findEntry(id)!!.categoryId)
        undo(removed)
        assertFalse(categories().single().isDeleted)
    }
    @Test fun H027_renameTagCascade() = scenario {
        val id = seedIdea()
        commit("出行标签改成户外", label("tag", "rename", "出行", "newName" to "户外"))
        matches(call("query_ideas", "tag" to "户外"), id)
    }
    @Test fun H028_hideUsedTagAndUndo() = scenario {
        val id = seedIdea()
        val removed = commit("删除出行标签", label("tag", "delete", "出行"))
        assertTrue(ideas.findWithTags(id)!!.tags.single().tagDeleted)
        undo(removed)
        assertFalse(ideas.findWithTags(id)!!.tags.single().tagDeleted)
    }
    @Test fun H029_tagAndCategoryNamespaces() = scenario {
        ledger.addCategory("餐饮")
        commit("新增同名想法标签餐饮", label("tag", "create", "餐饮"))
        val list = read(call("query_labels", "kind" to "tag"))
        assertEquals("餐饮", list.getJSONArray("tags").getJSONObject(0).getString("name"))
        assertFalse(list.has("categories"))
        assertEquals("餐饮", categories().single().name)
    }
    @Test fun H030_missingRenameTarget() = scenario {
        ideas.addTag("旅行")
        reject("缺少要改的新名称", label("tag", "rename", "旅行"))
    }

    @Test fun H031_skipMiddle() = scenario {
        val rows = pending("添加三个待办", task("甲"), task("乙"), task("丙"))
        choose(rows, setOf(rows[0].id, rows[2].id))
        assertEquals(setOf("甲", "丙"), taskList().map { it.title }.toSet())
    }
    @Test fun H032_rejectEntireSelection() = scenario {
        val rows = pending("添加想法和任务", idea("做陶器"), task("预约"))
        choose(rows, emptySet())
        assertTrue(taskList().isEmpty() && ideaList().isEmpty())
    }
    @Test fun H033_onlyLedgerSelected() = scenario {
        ledger.addCategory("餐饮")
        val rows = pending("记餐费并加待办", task("报销"), entry("23.60"))
        choose(rows, setOf(rows.last().id))
        assertTrue(taskList().isEmpty())
        assertEquals(2360L, entries().single().amountFen)
    }
    @Test fun H034_skipNewLabels() = scenario {
        val rows = pending("记想法和新标签", idea("城市夜景", "tags" to "城市"), idea("日出", "tags" to "自然"))
        choose(rows, setOf(rows.first().id))
        assertEquals("城市", tags().single().name)
    }
    @Test fun H035_partialUndo() = scenario {
        val saved = choose(pending("加两条待办", task("买票"), task("拿包")))
        undo(saved.last(), saved.last().id)
        assertEquals("买票", taskList().single().title)
        val interaction = interactions.byBatch(saved.first().conversationId, saved.first().batchId!!).single()
        assertEquals(ExecutionStatus.PartiallyUndone, interaction.executionStatus)
    }
    @Test fun H036_fullMixedUndo() = scenario {
        ledger.addCategory("餐饮")
        val saved = choose(pending("记餐费及想法", entry("19"), idea("复刻蛋糕")))
        undo(saved.first())
        assertTrue(entries().isEmpty() && ideaList().isEmpty())
    }
    @Test fun H037_batchConflictRollsBackEarlierInsert() = scenario {
        val id = timed()
        val rows = pending("建新待办并改取拍子", task("打球"), edit(id, "title" to "取球拍"))
        tasks.rename(id, "手动更新")
        val error = runCatching { choose(rows) }.exceptionOrNull()
        assertTrue(error is OperationRejected || error is IllegalStateException)
        assertEquals("手动更新", taskList().single().title)
    }
    @Test fun H038_unselectedEditRemainsUnchanged() = scenario {
        val a = timed()
        val b = tasks.create("训练", "")
        val rows = pending("修改两个标题", edit(a, "title" to "取球拍"), edit(b, "title" to "打球"))
        choose(rows, setOf(rows.last().id))
        assertEquals("取拍子", tasks.findActive(a)!!.title)
        assertEquals("打球", tasks.findActive(b)!!.title)
    }
    @Test fun H039_partialDeleteReceipt() = scenario {
        val a = timed()
        val b = seedIdea()
        val rows = pending("删除任务和想法", delete(a), delete(b, "idea"))
        choose(rows, setOf(rows.first().id))
        val item = interactions.byBatch(rows.first().conversationId, rows.first().batchId!!).single()
        val result = JSONObject(requireNotNull(item.result))
        assertEquals(1, result.getInt("done"))
        assertEquals(1, result.getInt("skipped"))
        assertNotNull(ideas.findWithTags(b))
        assertNull(tasks.findActive(a))
    }
    @Test fun H040_editSecondBeforeChoosing() = scenario {
        ledger.addCategory("餐饮")
        val rows = pending("记午餐和晚餐", entry("20", "title" to "午餐"), entry("30", "title" to "晚餐"))
        writes.revise(rows.last(), mapOf("amount" to "31.35"))
        choose(rows, setOf(rows.last().id))
        assertEquals("晚餐", entries().single().title)
        assertEquals(3135L, entries().single().amountFen)
    }
}
