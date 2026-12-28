package cn.jkp.qingji

import cn.jkp.qingji.data.settings.WeekViewStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource

/** 设备用例显式选择起始布局，退出后还原进程内布局状态。 */
class WeekViewRule(private val grid: Boolean) : ExternalResource() {
    private val store = WeekViewStore()
    private var previous = false

    override fun before() = runBlocking {
        previous = store.grid.first()
        store.setGrid(grid)
    }

    override fun after() = runBlocking { store.setGrid(previous) }
}
