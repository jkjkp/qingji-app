package cn.jkp.qingji.ui.tasks

import org.junit.Assert.assertEquals
import org.junit.Test

class TasksStateTest {
    @Test
    fun undoRestoresDeletedTaskWithoutLosingOtherEdits() {
        val first = TaskSample(1, "first", "今天", "10:00")
        val second = TaskSample(2, "second", "今天", "11:00")
        val state = TasksState(listOf(first, second))
        state.remove(first)
        state.update(second.copy(done = true))
        state.restore(first)
        assertEquals(listOf(first, second.copy(done = true)), state.tasks)
    }
}
