package cn.jkp.qingji

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.ui.mine.DayActivityScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DayActivityScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun waitingForFirstQueryShowsNeitherProgressNorEmptyMessage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val executor = Executors.newSingleThreadExecutor()
        val gate = CountDownLatch(1)
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java)
            .setQueryExecutor(executor).build()
        val day = LocalDate.of(2026, 12, 14)
        val now = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val app = AppContainer(context, timeProvider = TimeProvider { now }, databaseFactory = { db })
        try {
            executor.execute { gate.await(15, TimeUnit.SECONDS) }
            compose.setContent {
                QingjiTheme {
                    CompositionLocalProvider(LocalAppContainer provides app) {
                        DayActivityScreen(day, {}, {}, { _, _ -> }, Modifier.fillMaxSize().safeDrawingPadding())
                    }
                }
            }
            compose.onNodeWithText("12月14日").assertIsDisplayed()
            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
                .assertDoesNotExist()
            compose.onNodeWithText("当天暂无", substring = true).assertDoesNotExist()
            gate.countDown()
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("当天暂无", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("回到今天").assertDoesNotExist()
        } finally {
            gate.countDown()
            db.close()
            executor.shutdown()
        }
    }

    @Test fun dateNavigationAndDetailReturnKeepTheTimeline() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val today = LocalDate.now()
        fun at(hour: Int, minute: Int) = today.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        var now = at(8, 0)
        val app = AppContainer(context, timeProvider = TimeProvider { now }, databaseFactory = { db })
        val previous = runBlocking { app.heatScopeStore.scope.first() }
        try {
            runBlocking {
                app.heatScopeStore.set("全部")
                repeat(10) { app.tasks.create("回顾第${it}项", "") }
                now = at(9, 15)
                app.tasks.create("预约周末洗车", "")
                now = at(10, 20)
                val report = app.tasks.create("整理项目进度", "")
                now = at(10, 45)
                app.tasks.rename(report, "整理本周项目进度")
                now = at(11, 10)
                val deleted = app.tasks.create("购买打印纸", "")
                now = at(11, 30)
                app.tasks.delete(deleted)
                now = at(12, 10)
                val cat = app.ledger.addCategory("餐饮")
                val meal = LedgerInput("expense", false, "25", cat, "午餐", now)
                val id = app.ledger.save(null, meal)
                now = at(12, 25)
                app.ledger.save(id, meal.copy(amount = "28"))
                now = at(16, 40)
                app.ideas.save(null, IdeaInput("周末去植物园", now, emptySet(), listOf("周末")))
            }
            compose.setContent {
                QingjiTheme {
                    CompositionLocalProvider(LocalAppContainer provides app) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            MineHost("system", {}, Modifier.safeDrawingPadding())
                        }
                    }
                }
            }
            compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true)
                .performSemanticsAction(SemanticsActions.OnClick)
            waitFor("周末去植物园")
            compose.onNodeWithText("16:40").assertIsDisplayed()
            compose.onNodeWithText("金额  ¥25.00 → ¥28.00").assertExists()
            compose.onNodeWithText("删除待办").assertHasNoClickAction()
            runBlocking { app.heatScopeStore.set("想法") }
            waitFor("想法 1")
            compose.onNodeWithText("−¥28.00").assertDoesNotExist()
            runBlocking { app.heatScopeStore.set("全部") }
            waitFor("−¥28.00")
            compose.onNodeWithContentDescription("后一天").assertIsNotEnabled()
            compose.onNodeWithContentDescription("前一天").performClick()
            waitFor("当天暂无操作")
            runBlocking { app.heatScopeStore.set("账目") }
            waitFor("当天暂无账目操作")
            compose.onNodeWithText("回到今天").performScrollTo().performClick()
            waitFor("−¥28.00")
            compose.onNodeWithText("回到今天").assertDoesNotExist()
            runBlocking { app.heatScopeStore.set("全部") }
            waitFor("周末去植物园")
            compose.onNodeWithContentDescription("前一天").performClick()
            waitFor("当天暂无操作")
            compose.onNodeWithContentDescription("后一天").performClick()
            waitFor("周末去植物园")
            compose.onNodeWithText("周末去植物园").performClick()
            compose.waitUntil(5000) {
                compose.onAllNodesWithContentDescription("删除想法").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("返回").performClick()
            compose.onNodeWithText("−¥28.00").performClick()
            waitFor("编辑账目")
            compose.onNodeWithContentDescription("返回").performClick()
            compose.onNodeWithTag("dayActivity").performScrollToNode(hasText("回顾第0项"))
            compose.onNodeWithText("回顾第0项").performClick()
            waitFor("编辑待办")
            compose.onNodeWithContentDescription("返回").performClick()
            compose.onNodeWithText("回顾第0项").assertIsDisplayed()
            compose.onNodeWithContentDescription("返回").performClick()
            compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true).assertExists()
        } finally {
            runBlocking { app.heatScopeStore.set(previous) }
            db.close()
        }
    }

    private fun waitFor(text: String) {
        compose.waitUntil(5000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
}
