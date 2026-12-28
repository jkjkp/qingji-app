package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.task.TaskDetailsInput
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V2ActionTaskTest : V2ActionFixture() {
    private val date = "2026-12-27"
    private val repeat = "DAILY|2026-12-27||08:00,20:00||"
    private fun query(vararg fields: Pair<String, Any>) = call("query_tasks", *fields)

    @Test fun A001_unscheduled() = scenario {
        val row = commit("新增待办带杯子", task("带杯子"))
        val saved = taskList().single()
        assertEquals(saved.id, row.targetId)
        assertEquals("带杯子", saved.title)
        assertNull(saved.dueDate)
        assertFalse(saved.startReminder || saved.dueReminder)
    }
    @Test fun A002_placeAndDuplicateNote() = scenario {
        commit("回宿舍带肥皂", task("带肥皂", "note" to "回宿舍带肥皂"))
        val saved = taskList().single()
        assertEquals("回宿舍带肥皂", saved.title)
        assertNull(saved.note)
    }
    @Test fun A003_dateOnly() = scenario {
        commit("添加待办，12月27日洗车", task("洗车", "dueDate" to date))
        val saved = taskList().single()
        assertEquals(date, saved.dueDate)
        assertNull(saved.dueTime)
        assertTrue(saved.dueReminder)
    }
    @Test fun A004_explicitSilent() = scenario {
        commit("添加待办，12月27日早九点寄件，不用提醒",
            task("寄件", "dueDate" to date, "dueTime" to "09:00", "dueReminder" to false))
        val saved = taskList().single()
        assertEquals("09:00", saved.dueTime)
        assertFalse(saved.dueReminder)
    }
    @Test fun A005_crossDay() = scenario {
        commit("新增跨夜值班，27日23点到28日1点", task("值班",
            "startDate" to date, "startTime" to "23:00", "dueDate" to "2026-12-28", "dueTime" to "01:00"))
        val saved = taskList().single()
        assertEquals(listOf(date, "23:00", "2026-12-28", "01:00"),
            listOf(saved.startDate, saved.startTime, saved.dueDate, saved.dueTime))
        assertTrue(saved.startReminder && saved.dueReminder)
    }
    @Test fun A006_recurringSlots() = scenario {
        commit("添加待办，每天八点和二十点打卡", task("打卡", "repeatRule" to repeat))
        val saved = taskList().single()
        assertEquals(repeat, saved.repeatRule)
        matches(query("section" to "常规"), saved.id)
    }
    @Test fun A007_invalidCalendar() = scenario {
        reject("安排在二月三十日交表", task("交表", "dueDate" to "2027-02-30"))
    }
    @Test fun A008_blankTitle() = scenario { reject("新建空标题", task("   ")) }
    @Test fun A009_timeWithoutDate() = scenario {
        reject("只有时刻的无效输入", task("检查", "startTime" to "08:30"))
    }
    @Test fun A010_legacyDraftRetainsNote() = scenario {
        val rows = pending("带资料，备注A楼", task("带资料", "note" to "A楼"), legacy = true)
        db.sessions.store.trimCache()
        choose(rows)
        assertEquals("A楼", taskList().single().note)
    }

    @Test fun A011_caseInsensitiveTitle() = scenario {
        val id = tasks.create("去YONEX取拍子", "")
        tasks.create("带杯子", "")
        matches(query("keyword" to "yonex"), id)
    }
    @Test fun A012_noteOnly() = scenario {
        val id = tasks.create("买咖啡", "二楼")
        tasks.create("买咖啡", "三楼")
        matches(query("keyword" to "二楼"), id)
    }
    @Test fun A013_sectionAndKeyword() = scenario {
        timed("取拍子", "2026-12-26")
        val id = timed()
        timed("取快递")
        matches(query("section" to "明天", "keyword" to "取拍"), id)
    }
    @Test fun A014_completionWindow() = scenario {
        val id = timed()
        tasks.setCompleted(id, true)
        timed("另一件")
        val result = matches(query("date_field" to "completed", "start" to "2026-12-26", "end" to "2026-12-26"), id)
        assertTrue(result.getJSONArray("items").getJSONObject(0).getBoolean("completed"))
    }
    @Test fun A015_startAndDueAreDistinct() = scenario {
        val id = requireNotNull(tasks.saveRecord(null, TaskDetailsInput("跨天", "", date, "", "2026-12-28", "")))
        matches(query("date_field" to "start", "end" to date), id)
        matches(query("date_field" to "due", "end" to date))
    }
    @Test fun A016_overdueBoundary() = scenario {
        val id = timed("到点", "2026-12-26", "12:00", "14:00")
        timed("未到", "2026-12-26", "12:00", "14:01")
        val result = matches(query("section" to "已逾期"), id)
        assertTrue(result.getJSONArray("items").getJSONObject(0).getBoolean("overdue"))
    }
    @Test fun A017_noScheduleExcludesTimed() = scenario {
        val id = tasks.create("无日期", "")
        timed()
        matches(query("section" to "未安排"), id)
    }
    @Test fun A018_reversedWindow() = scenario {
        timed()
        assertTrue(read(query("start" to date, "end" to "2026-12-26")).has("error"))
    }
    @Test fun A019_summaryAndPageCoverage() = scenario {
        val expected = (1..21).map { tasks.create("报告$it", "") }.toSet()
        val summary = read(query())
        assertEquals("summary", summary.getString("coverage"))
        assertEquals(0, summary.getJSONArray("items").length())
        val first = read(query("result_handle" to summary.getString("result_handle")))
        val last = read(query("result_handle" to first.getString("result_handle")))
        val all = listOf(first, last).flatMap { page ->
            val refs = page.getJSONArray("refs")
            (0 until refs.length()).map { refs.getJSONObject(it).getLong("id") }
        }
        assertEquals(21, all.size)
        assertEquals(expected, all.toSet())
    }
    @Test fun A020_invalidCursor() = scenario {
        timed()
        assertTrue(read(query("keyword" to "拍", "result_handle" to "query_tasks-forged:20")).has("error"))
    }

    @Test fun A021_renameRetainsSchedule() = scenario {
        val id = timed()
        commit("取拍子改名为取球拍", edit(id, "title" to "取球拍"))
        val item = taskList().single()
        assertEquals(id, item.id)
        assertEquals("取球拍", item.title)
        assertEquals("15:00", item.startTime)
    }
    @Test fun A022_clearNote() = scenario {
        val id = timed()
        commit("清空取拍子的备注", edit(id, "note" to ""))
        assertNull(tasks.findActive(id)!!.note)
    }
    @Test fun A023_moveDeadlineOnly() = scenario {
        val id = timed()
        commit("截止改到20点", edit(id, "dueTime" to "20:00"))
        val saved = taskList().single()
        assertEquals("15:00", saved.startTime)
        assertEquals("20:00", saved.dueTime)
    }
    @Test fun A024_disableOnlyStartReminder() = scenario {
        val id = timed()
        commit("关闭开始提醒", edit(id, "startReminder" to false))
        val saved = taskList().single()
        assertFalse(saved.startReminder)
        assertTrue(saved.dueReminder)
    }
    @Test fun A025_postponePreservesDuration() = scenario {
        val id = timed()
        commit("推迟到28日22点开始", edit(id, "postponeTo" to "2026-12-28", "postponeTime" to "22:00"))
        val saved = taskList().single()
        assertEquals("2026-12-29", saved.dueDate)
        assertEquals("02:00", saved.dueTime)
    }
    @Test fun A026_removeSchedule() = scenario {
        val id = timed()
        commit("把取拍子改成未安排", edit(id, "startDate" to "", "startTime" to "", "dueDate" to "",
            "dueTime" to "", "startReminder" to false, "dueReminder" to false))
        matches(query("section" to "未安排"), id)
    }
    @Test fun A027_rejectMixedPostpone() = scenario {
        reject("不合法的组合参数", edit(timed(), "postponeTo" to date, "title" to "其他"))
    }
    @Test fun A028_invalidFieldForTask() = scenario {
        reject("不能给待办填金额", edit(timed(), "amount" to "45"))
    }
    @Test fun A029_cancelEdit() = scenario {
        cancel("把取拍子改为取快递", edit(timed(), "title" to "取快递"))
    }
    @Test fun A030_undoRestoresBothFields() = scenario {
        val id = timed()
        undo(commit("改标题和备注", edit(id, "title" to "取车", "note" to "停车场")))
        val old = tasks.findActive(id)!!
        assertEquals("取拍子", old.title)
        assertEquals("穿好再取", old.note)
    }

    @Test fun A031_deleteByIdentity() = scenario {
        val a = tasks.create("同名", "甲")
        val b = tasks.create("同名", "乙")
        commit("删除备注是甲的同名待办", delete(a))
        assertNull(tasks.findActive(a))
        matches(query(), b)
    }
    @Test fun A032_cancelDelete() = scenario { cancel("删除取拍子", delete(timed())) }
    @Test fun A033_unknownId() = scenario { reject("删除不存在的待办", delete(997)) }
    @Test fun A034_hiddenRecord() = scenario {
        val id = timed()
        tasks.delete(id)
        reject("重复删除", delete(id))
    }
    @Test fun A035_restoreCompleted() = scenario {
        val id = timed()
        tasks.setCompleted(id, true)
        val before = tasks.findActive(id)!!.completedTime
        undo(commit("删除已完成的取拍子", delete(id)))
        assertEquals(before, tasks.findActive(id)!!.completedTime)
        matches(query("section" to "已完成"), id)
    }
    @Test fun A036_restoreSchedule() = scenario {
        val id = timed()
        val deleted = commit("删除取拍子", delete(id))
        matches(query("section" to "明天"))
        undo(deleted)
        val saved = tasks.findActive(id)!!
        assertTrue(saved.startReminder && saved.dueReminder)
        assertEquals("19:00", saved.dueTime)
    }
    @Test fun A037_deleteEntryAndRestoreTotal() = scenario {
        val category = ledger.addCategory("餐饮")
        val id = ledger.save(null, LedgerInput("expense", false, "9.96", category, "", now))
        val deleted = commit("删除这笔餐费", delete(id, "entry"))
        assertTrue(entries().isEmpty())
        undo(deleted)
        assertEquals(996L, entries().single().amountFen)
    }
    @Test fun A038_deleteIdeaKeepsTags() = scenario {
        val id = ideas.save(null, IdeaInput("海边", now, emptySet(), listOf("风景")))
        commit("删除海边这条想法", delete(id, "idea"))
        assertNull(ideas.findWithTags(id))
        assertEquals("风景", tags().single().name)
    }
    @Test fun A039_rejectDeleteWithEditedFields() = scenario {
        reject("删除不能改标题", call("propose_delete", "kind" to "task", "id" to timed(), "title" to "其他"))
    }
    @Test fun A040_deleteRecurring() = scenario {
        val id = requireNotNull(tasks.saveRecord(null, TaskDetailsInput("打卡", "", "", "", "", "", repeatRule = repeat)))
        commit("删除整个重复待办", delete(id))
        matches(query("section" to "常规"))
        assertNull(tasks.findActive(id))
    }
}
