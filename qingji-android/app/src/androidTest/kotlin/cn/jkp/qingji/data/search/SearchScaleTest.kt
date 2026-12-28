package cn.jkp.qingji.data.search

import android.util.Log
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.SearchQuery
import cn.jkp.qingji.ui.tasks.presentTasks
import cn.jkp.qingji.ui.tasks.TaskRowCache
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.ZonedDateTime
import kotlin.system.measureTimeMillis

/** 仅显式 perfLists=1 时在独立内存库生成数据。比较相同查询、相同结果的不同路径。 */
class SearchScaleTest {
    @Test fun mixedSearchAndTaskPresentation() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("perfLists") == "1")
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext,
            QingjiDatabase::class.java).build()
        try {
            val sql = db.openHelper.writableDatabase
            val series = "WITH RECURSIVE n(x) AS (VALUES(1) UNION ALL SELECT x+1 FROM n WHERE x < 40000) "
            sql.execSQL(series + "INSERT INTO task(title,create_time,update_time) SELECT '记录'||x,1,x FROM n")
            sql.execSQL(series + "INSERT INTO idea(content,occurred_time,create_time,update_time) SELECT '记录'||x,1,1,x FROM n WHERE x<=30000")
            sql.execSQL("INSERT INTO ledger_category(id,name,create_time,update_time) VALUES(900,'样本',1,1)")
            sql.execSQL(series + "INSERT INTO ledger_entry(entry_type,amount_fen,category_id,note,occurred_time,create_time,update_time) " +
                "SELECT 'expense',100,900,'记录'||x,1,1,x FROM n WHERE x<=30000")
            val repo = SearchRepository(db)
            val query = SearchQuery("记录", setOf(SearchKind.TODO))
            val tasks = (1L..10000L).map { TaskEntity(id = it, title = "样本$it", createTime = it,
                updateTime = it, dueDate = "2026-12-17", dueTime = "11:00", completedTime = if (it % 2 == 0L) it else null) }
            val now = ZonedDateTime.parse("2026-12-17T09:00:00+08:00[Asia/Shanghai]")
            val filter = query.copy(text = "")
            repeat(3) {
                val all = measureTimeMillis { assertEquals(100000, repo.counts(query).values.sum()) }
                val locked = measureTimeMillis { assertEquals(40000, repo.counts(query, true)[SearchKind.TODO]) }
                val offset = measureTimeMillis { assertEquals(10000L, repo.search(filter, offset = 30000).first().id) }
                val cursor = SearchCursor(0, 0, 10001, "TODO", 10001)
                val keyset = measureTimeMillis { assertEquals(10000L, repo.page(filter, cursor).items.first().id) }
                val cache = TaskRowCache()
                val render = measureTimeMillis { assertEquals(5000, presentTasks(tasks, emptyList(), now, cache).derived.doneRows.size) }
                val changed = tasks.toMutableList().also { it[0] = it[0].copy(title = "单条修改") }
                val edit = measureTimeMillis {
                    assertEquals("单条修改", presentTasks(changed, emptyList(), now, cache).rows.first().title)
                }
                Log.i("QingjiLists", "all=$all locked=$locked offset=$offset cursor=$keyset taskMs=$render editMs=$edit")
            }
        } finally {
            db.close()
        }
    }
}
