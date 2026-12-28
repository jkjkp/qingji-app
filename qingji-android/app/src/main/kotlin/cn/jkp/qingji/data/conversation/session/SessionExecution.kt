package cn.jkp.qingji.data.conversation.session

import androidx.room.withTransaction
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.CancellationException
import java.security.MessageDigest

internal fun String.fingerprint() = MessageDigest.getInstance("SHA-256").digest(toByteArray()).hex()

/** 同一会话锁内先提交 intent，再调用此入口。只捕获明确的业务拒绝，存储异常必须保留意图。 */
internal class SessionExecution(
    private val db: QingjiDatabase,
    private val clock: TimeProvider,
    private val report: (String) -> Unit,
) {
    private val dao = db.sessionIndex()

    suspend fun complete(
        handle: SessionStore.Handle,
        execute: suspend (IntentEvent) -> String,
        publish: SessionTransaction.(IntentEvent, AgentExecution) -> Unit,
        reject: SessionTransaction.(IntentEvent, String) -> Unit,
    ) {
        val intent = handle.state.pending ?: return
        val id = handle.state.id
        val hash = intent.request.fingerprint()
        val key = intent.operationId
        val execution = try {
            db.withTransaction {
                val saved = dao.execution(key)
                if (saved != null) {
                    check(saved.sessionId == id && saved.kind == intent.kind && saved.requestHash == hash) {
                        "操作凭据不匹配，已停止执行"
                    }
                    checkNotNull(saved.receipt) { "操作已执行，缺少可恢复结果" }
                    saved
                } else {
                    val receipt = execute(intent)
                    AgentExecution(key, id, intent.kind, hash, clock.nowMillis(), receipt)
                        .also { dao.insertExecution(it) }
                }
            }
        } catch (e: OperationRejected) {
            // 业务校验失败、事务已经回滚。数据库错误和取消绝不能走此分支。
            handle.write {
                reject(intent, e.message.orEmpty())
                record(Settled(key, "failed", clock.nowMillis()))
            }
            throw e
        }
        handle.write {
            publish(intent, execution)
            record(Settled(key, "done", execution.committedAt))
        }
        release(key)
    }

    suspend fun release(key: String) {
        try {
            dao.releaseReceipt(key)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            report("业务结果已保存，临时凭据待清理")
        }
    }
}

internal class OperationRejected(reason: String) : Exception(reason)
