package cn.jkp.qingji.data.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 周视图布局只在当前进程内记忆：冷启动默认日程，本次运行内切到时间表后再次进入仍保留。
 * 进程退出即失效，不写入 DataStore；浏览的日期和滚动位置仍由页面保存。
 */
internal class WeekViewStore {
    val grid: StateFlow<Boolean> = gridState

    suspend fun setGrid(enabled: Boolean) {
        gridState.value = enabled
    }

    companion object {
        private val gridState = MutableStateFlow(false)
    }
}
