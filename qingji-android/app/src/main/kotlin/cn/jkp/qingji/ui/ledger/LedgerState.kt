package cn.jkp.qingji.ui.ledger

import androidx.compose.runtime.*
import cn.jkp.qingji.data.ledger.LedgerRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Screen-owned operations; drafts and undo receipts are saved by the host. */
class LedgerState(val repository: LedgerRepository, private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun clearError() { error = null }
    fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: IllegalArgumentException) { error = e.message ?: "输入无效" }
            catch (_: Exception) { error = "操作失败，请重试；输入已保留" }
            finally { busy = false }
        }
    }
}
