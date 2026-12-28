package cn.jkp.qingji.agent

import android.app.*
import android.os.PowerManager
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.MainActivity
import cn.jkp.qingji.QingjiApplication
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.conversation.*
import cn.jkp.qingji.agent.loop.*
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.Completion
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*

class TurnServiceTest {
    @Test fun interruptWaitsForStopBeforeNextMessage() = runBlocking<Unit> {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val coordinator = (ctx.applicationContext as QingjiApplication).container.turnCoordinator
        val repo = TurnRepository(QingjiDatabase.getInstance(ctx))
        val turn = repo.start("测试打断", "fake", "https://example.invalid", "{}")
        val cid = turn.conversationId
        try {
            val started = CompletableDeferred<Unit>()
            val loop = TurnLoop(repo, ToolRegistry(emptyList()), Model { _, _, _ ->
                started.complete(Unit)
                awaitCancellation()
            })
            withContext(Dispatchers.Main) { coordinator.start(turn) { loop.run(cid, turn.id) } }
            withTimeout(15000) { started.await() }
            withContext(Dispatchers.Main) { coordinator.interruptForMessage(cid) }
            assertNull(coordinator.active.value)
            assertTrue(repo.turn(cid, turn.id).abortRequested)
            val next = repo.start("补充说明", "fake", "https://example.invalid", "{}", cid)
            assertEquals("running", next.status)
            repo.checkpoint(next, "terminal")
        } finally {
            withContext(Dispatchers.Main) { coordinator.interruptForMessage(cid) }
            repo.deleteSession(cid)
        }
    }

    @Test fun lifecycle() = runBlocking<Unit> {
        val phase = InstrumentationRegistry.getArguments().getString("testTurn")
        Assume.assumeTrue(phase != null)
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val coordinator = (ctx.applicationContext as QingjiApplication).container.turnCoordinator
        val repo = TurnRepository(QingjiDatabase.getInstance(ctx))
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            val row = repo.start("隔离设备生命周期测试","fake","https://example.invalid","{}")
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val loop = TurnLoop(repo,ToolRegistry(emptyList()),Model { _,_,_ ->
                started.complete(Unit)
                release.await()
                Completion.Success("完成",emptyList(),"stop")
            })
            scenario.onActivity { coordinator.start(row) { loop.run(row.conversationId, row.id) } }
            withTimeout(10000) { started.await() }
            if (phase == "denied") {
                assertFalse(manager.areNotificationsEnabled())
                assertFalse(manager.activeNotifications.any { it.id == 700 })
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                withTimeout(5000) { coordinator.active.first { it == null } }
                assertEquals("running",repo.turn(row.conversationId, row.id).status)
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            } else {
                withTimeout(6000) { while (!manager.activeNotifications.any { it.id == 700 }) delay(80) }
                when (phase) {
                    "remove" -> scenario.onActivity { it.finishAndRemoveTask() }
                    "screen" -> {
                        inst.uiAutomation.executeShellCommand("input keyevent 223").close()
                        withTimeout(6000) { while (ctx.getSystemService(PowerManager::class.java).isInteractive) delay(100) }
                    }
                    "home" -> scenario.onActivity { it.moveTaskToBack(true) }
                    else -> error("unknown phase")
                }
                withTimeout(6000) { while (coordinator.visible) delay(100) }
            }
            release.complete(Unit)
            withTimeout(10000) { coordinator.active.first { it == null } }
            assertEquals("terminal",repo.turn(row.conversationId, row.id).status)
            assertEquals("完成",repo.messages(row.conversationId).first().last().content)
            if (phase != "denied") withTimeout(6000) {
                while (manager.activeNotifications.any { it.id == 700 || it.tag == "turn-end" }) delay(100)
            }
        } finally {
            if (phase == "screen") inst.uiAutomation.executeShellCommand("input keyevent 224").close()
            scenario.close()
        }
    }
}
