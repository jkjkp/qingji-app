package cn.jkp.qingji.agent.tools

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.data.task.TaskRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class LedgerEvidenceTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext,
        QingjiDatabase::class.java).build()
    private val ledger = LedgerRepository(db)
    private val tools = ToolRegistry(readTools(TaskRepository(db), ledger, SearchRepository(db)))
    private val date = LocalDate.of(2026,11,30)
    private val time = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val category by lazy { runBlocking { ledger.addCategory("样本") } }
    private val range get() = JSONObject().put("start",date.toString()).put("end",date.toString())
    private suspend fun read(args: JSONObject, name: String = "query_ledger") =
        tools.prepare(ToolCall("q",name,args.toString())).run()
    private suspend fun save(title: String, note: String, at: Long = time) =
        ledger.save(null, LedgerInput("expense",false,"1",category,note,at,title))
    @After fun close() = db.close()

    @Test fun trendsUseAllFilteredRecordsAndKeepDaysWithoutSpending() = runBlocking {
        repeat(21) { save("午餐","") }
        val third = date.plusDays(2)
        ledger.save(null,LedgerInput("income",false,"9",category,"",third.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()))
        suspend fun chart(mode: String, type: String = "all") = read(range.put("end",third.toString())
            .put("want",mode).put("type",type)).getJSONObject("chart_spec")
        fun values(spec: JSONObject) = spec.getJSONArray("points").let { rows ->
            List(rows.length()) { rows.getJSONObject(it).getLong("value") }
        }
        val trend = chart("trend")
        assertEquals("line", trend.getString("type"))
        assertEquals(listOf(2100L,0L,0L),values(trend))
        assertEquals(listOf(0L,0L,900L),values(chart("trend","income")))
        val net = chart("balance")
        assertEquals("diverging", net.getString("type"))
        assertEquals(listOf(-2100L,0L,900L),values(net))
        val months = read(range.put("end",third.toString()).put("want","balance").put("grain","month"))
        assertEquals(listOf(-2100L,900L),values(months.getJSONObject("chart_spec")))
    }

    @Test fun categoriesSelectSharesOrRanksAndRefundsCannotCreateNegativeSlices() = runBlocking {
        save("晚餐","")
        val ride = ledger.addCategory("出行")
        ledger.save(null, LedgerInput("expense",false,"3",ride,"出行",time))
        suspend fun chart(mode: String, style: String? = null) =
            read(range.put("want",mode).put("chart",style)).getJSONObject("chart_spec")
        val pie = chart("category_share")
        assertEquals("pie",pie.getString("type"))
        assertEquals(7500,pie.getJSONArray("points").getJSONObject(0).getInt("share"))
        assertEquals("bar",chart("category_rank").getString("type"))
        assertEquals("bar",chart("category_share","bar").getString("type"))
        assertEquals("pie",chart("category_rank","pie").getString("type"))
        ledger.save(null, LedgerInput("income",true,"2",category,"退款",time))
        val fallback = chart("category_share","pie")
        assertEquals("bar",fallback.getString("type"))
        val refund = fallback.getJSONArray("points").getJSONObject(1)
        assertEquals(-100L,refund.getLong("value"))
        assertFalse(refund.has("share"))
    }

    @Test fun e01LastMissingAndCoverageBoundaries() = runBlocking {
        for (count in 0..27) {
            if (count > 0) save(if (count == 1) "" else "缴费","缴费",time + count)
            if (count !in listOf(0,1,20,21,27)) continue
            val summary = read(range)
            assertEquals(count,summary.getInt("count"))
            if (count > 20) {
                assertEquals("summary",summary.getString("coverage"))
                assertEquals(0,summary.getJSONArray("items").length())
            }
            val audit = read(range.put("want","title_audit"))
            assertEquals(count,audit.getInt("checked"))
            assertEquals(minOf(1,count),audit.getInt("missing"))
            val items = mutableListOf<JSONObject>()
            var page = summary
            while (true) {
                val rows = page.getJSONArray("items")
                repeat(rows.length()) { items += rows.getJSONObject(it) }
                if (!page.has(HANDLE)) break
                check(items.size < count)
                page = read(range.put(HANDLE,page.getString(HANDLE)))
            }
            assertEquals(count,items.map { it.getLong("id") }.distinct().size)
            assertTrue(items.dropLast(1).all { it.getString("title")=="缴费" && !it.getBoolean("missing_title") })
            if (count>0) assertMissing(items.last())
        }
    }

    private fun assertMissing(row: JSONObject) {
        assertTrue(row.has("title") && row.isNull("title"))
        assertTrue(row.getBoolean("missing_title"))
        assertEquals("note",row.getString("display_source"))
        assertEquals(row.getString("note"),row.getString("display_name"))
    }

    @Test fun crossMonthSearchOverviewAndUnknown() = runBlocking {
        val note = "开头"+"待核对".repeat(60)+"尾部"
        val id = save("",note)
        save("缴费","缴费",date.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
        val all = JSONObject().put("scope","all")
        assertEquals(2,read(all).getInt("count"))
        assertEquals(1,read(range.put("missing_title","true")).getInt("count"))
        assertEquals(1,read(JSONObject(all.toString()).put("exact_title","缴费")).getInt("count"))
        assertEquals(0,read(range.put("id",(id+1).toString())).getInt("count"))
        assertTrue(read(range.put("scope","all")).has("error"))
        assertTrue(read(JSONObject()).has("error"))
        val fromSearch = read(JSONObject().put("keyword","尾部"),"search").getJSONArray("items").getJSONObject(0)
        assertEquals(note,fromSearch.getString("note"))
        assertMissing(fromSearch)
        assertMissing(read(range,"query_overview").getJSONObject("ledger").getJSONArray("items").getJSONObject(0))
        val entry = ledger.findEntry(id)!!
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            db.ledger().update(entry.copy(title=" \t　\n"))
        }
        assertEquals(1,read(range.put("want","title_audit")).getInt("missing"))
    }

    @Test fun cursorRejectsChangedScopeAndEditsEvenAtIdenticalTime() = runBlocking {
        val ids = List(21) { save("","水费") }
        val q = range.put("want","title_audit")
        val first = read(q)
        val next = q.put(HANDLE, first.getString(HANDLE))
        assertEquals(ids.first(), read(next).getJSONArray("items").getJSONObject(0).getLong("id"))
        assertEquals("stale",read(JSONObject(next.toString()).put("keyword","水费")).getString("coverage"))
        val old = ledger.findEntry(ids.first())!!
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            db.ledger().update(old.copy(title="水费"))
        }
        assertEquals("stale",read(next).getString("coverage"))
        assertEquals(20,read(range.put("want","title_audit")).getInt("missing"))
    }

    @Test fun whitespaceAndDeletedRowsAgreeWithMissingPredicate() = runBlocking {
        val titles=listOf(null,"","\u3000"," \t ","\u00a0","相同")
        for (title in titles) {
            val id=save("临时","相同")
            val original=ledger.findEntry(id)!!
            db.ledger().update(original.copy(title=title))
            val item=read(range.put("id",id.toString())).getJSONArray("items").getJSONObject(0)
            assertEquals(title.isNullOrBlank(),item.getBoolean("missing_title"))
            assertEquals(if (title.isNullOrBlank()) 1 else 0,
                read(range.put("id",id.toString()).put("want","title_audit")).getInt("missing"))
        }
        val id=save("","忽略")
        db.ledger().update(ledger.findEntry(id)!!.copy(isDeleted=true,deleteTime=time))
        assertEquals(5,read(range.put("missing_title","true")).getInt("count"))
    }

    @Test fun overviewAndListDistinguishSummaryFromCompleteRows() = runBlocking {
        repeat(27){save("采购","")}
        val result=read(range,"query_overview")
        assertEquals("summary",result.getString("coverage"))
        val lines=result.getJSONObject("ledger")
        assertEquals(27,lines.getInt("count"))
        assertEquals(20,lines.getJSONArray("items").length())
        assertEquals("page",lines.getString("coverage"))
        val tasks=TaskRepository(db)
        repeat(25) { tasks.create("样本$it","") }
        val summary=read(JSONObject(),"query_tasks")
        assertFalse(summary.has("count"))
        assertEquals(21,summary.getInt("count_at_least"))
    }
}
