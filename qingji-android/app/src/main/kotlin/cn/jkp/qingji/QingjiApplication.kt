package cn.jkp.qingji

import android.app.Application
import cn.jkp.qingji.reminder.Reminders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class QingjiApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observing = false
    private var idleTrim: kotlinx.coroutines.Job? = null

    internal fun visible() {
        idleTrim?.cancel()
        idleTrim = null
    }

    override fun onCreate() {
        super.onCreate()
        if (File(filesDir, "restore.pending").exists()) resumeRestore() else startObservers()
    }

    @Suppress("DEPRECATION") // 旧系统仍会在前台内存紧张时发出 RUNNING_LOW。
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            idleTrim?.cancel()
            idleTrim = scope.launch {
                kotlinx.coroutines.delay(60_000)
                releaseCaches()
            }
        } else if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) releaseCaches()
    }

    private fun releaseCaches() {
        container.taskSnapshots.presentation = null
        container.chatSnapshots.clear()
        cn.jkp.qingji.ui.chat.clearChatParsers()
        if (observing) scope.launch(Dispatchers.IO) { container.database.sessions.store.trimCache() }
    }

    private fun startObservers() {
        if (observing) return
        observing = true
        Reminders.observe(this, container.deepLinks)
        scope.launch(Dispatchers.IO) { container.warmUpDatabase() }
    }

    /** 异常退出后先续做同一份已确认的恢复，失败时保持可重试的独立界面。 */
    internal fun resumeRestore() {
        container.restoreState.value = RestoreState.Applying
        scope.launch {
            try {
                container.backup.resume()
                container.restoreState.value = RestoreState.Ready
                startObservers()
            } catch (_: Exception) {
                container.restoreState.value = RestoreState.Retry
            }
        }
    }
}

internal enum class RestoreState { Ready, Applying, Retry }
