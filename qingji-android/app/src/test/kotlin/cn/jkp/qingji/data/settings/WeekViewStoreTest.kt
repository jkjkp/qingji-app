package cn.jkp.qingji.data.settings

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WeekViewStoreTest {
    private val store = WeekViewStore()

    @Before fun setUp() = runBlocking { store.setGrid(false) }

    @After fun tearDown() = runBlocking { store.setGrid(false) }

    @Test fun defaultsToAgendaUntilProcessChangesIt() = runBlocking {
        assertFalse(WeekViewStore().grid.value)
        store.setGrid(true)
        // 同进程内再次进入周视图仍读到时间表；重置进程内状态后回到冷启动默认日程。
        assertTrue(WeekViewStore().grid.value)
        store.setGrid(false)
        assertFalse(WeekViewStore().grid.value)
    }
}
