package cn.jkp.qingji

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.ui.tasks.*
import cn.jkp.qingji.ui.theme.QingjiTheme
import java.time.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.assertEquals

class PostponeFlowTest {
    @get:Rule val compose = createComposeRule()
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), QingjiDatabase::class.java).build()
    private val now = LocalDateTime.parse("2026-12-19T19:38").atZone(ZoneId.systemDefault())
    private val repo = TaskRepository(db, TimeProvider { now.toInstant().toEpochMilli() })
    @After fun close() = db.close()

    private fun launch(start: String) {
        val initial = runBlocking {
            repo.save(null, TaskDetailsInput("打电话", "", start, "09:00", "2026-12-18", "11:00"))
            repo.save(null, TaskDetailsInput("今天的安排", "", "", "", "2026-12-19", ""))
            repo.observeTasks().first()
        }
        compose.setContent {
            val tasks by remember { repo.observeTasks() }.collectAsState(initial)
            val frame = remember(tasks) { presentTasks(tasks, emptyList(), now) }
            QingjiTheme {
                TasksScreen(remember { TasksState(emptyList()) }, tasks = frame.rows, daily = frame.derived,
                    today = now.toLocalDate(), onPostponeOne = { row, date, time, only ->
                        val snapshot = checkNotNull(repo.postponeTask(row.id, date.toString(), time, only, row.schedule))
                        val undo: suspend () -> Boolean = { repo.restorePostponed(listOf(snapshot)) }
                        undo
                    })
            }
        }
        compose.onNodeWithText("已逾期").performClick()
        compose.onNodeWithContentDescription("推迟：打电话").performClick()
    }

    private fun waitFor(text: String) {
        compose.waitUntil(8000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun saturdayToMondayRevealsCollapsedNextWeek() {
        launch("2026-12-18")
        compose.onNodeWithText("后天").performClick()
        waitFor("已移至后天")
        compose.onNodeWithText("已移至后天").performClick()
        waitFor("打电话")
        compose.onNodeWithText("打电话").assertIsDisplayed()
        compose.onNodeWithText("周一 09:00–11:00").assertIsDisplayed()
        val row = runBlocking { repo.observeTasks().first().single { it.title == "打电话" } }
        assertEquals("2026-12-21", row.startDate)
        assertEquals("2026-12-21", row.dueDate)
    }

    @Test fun multiDayExecutesDirectlyAndUndoRestoresOverdue() {
        launch("2026-12-16")
        compose.onNodeWithText("后天").performClick()
        // 跨天待办不再弹确认框，直接执行并弹出底部撤销提示。
        compose.onNodeWithText("推迟跨天待办").assertDoesNotExist()
        waitFor("撤销")
        val moved = runBlocking { repo.observeTasks().first().single { it.title == "打电话" } }
        assertEquals("2026-12-21", moved.startDate)
        assertEquals("2026-12-23", moved.dueDate)
        compose.onNodeWithText("撤销").performClick()
        waitFor("打电话")
        compose.onNodeWithContentDescription("推迟：打电话").assertIsDisplayed()
    }

    @Test fun invertedStartAfterDuePostponesWithoutBlocking() {
        launch("2026-12-22")
        compose.onNodeWithText("明天").performClick()
        waitFor("撤销")
        val moved = runBlocking { repo.observeTasks().first().single { it.title == "打电话" } }
        assertEquals("2026-12-20", moved.startDate)
        assertEquals("2026-12-20", moved.dueDate)
        assertEquals("11:00", moved.dueTime)
    }
}
