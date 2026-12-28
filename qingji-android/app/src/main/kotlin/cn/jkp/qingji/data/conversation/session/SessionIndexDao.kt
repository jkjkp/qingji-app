package cn.jkp.qingji.data.conversation.session

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

data class IndexCheck(
    val id: String, val fileSize: Long, val committedOffset: Long, val lastTxId: String?,
    val status: String, val pendingTurn: Long?, val pendingOperation: String?,
)

@Dao
interface SessionIndexDao {
    @Query("SELECT title FROM session_index WHERE id=:id AND status='ok'")
    fun title(id: String): Flow<String?>
    @Query("SELECT id FROM session_index WHERE id=:id AND status='ok'")
    suspend fun available(id: String): String?
    @Query("SELECT id FROM session_index WHERE status='ok' ORDER BY last_active_time DESC, id DESC LIMIT 1")
    suspend fun latest(): String?

    @Upsert suspend fun put(row: SessionIndexEntity)
    @Upsert suspend fun putBatch(rows: List<SessionIndexEntity>)
    @Query("""SELECT id, file_size AS fileSize, committed_offset AS committedOffset,
        last_tx_id AS lastTxId, status, pending_turn AS pendingTurn, pending_operation AS pendingOperation
        FROM session_index""")
    suspend fun checks(): List<IndexCheck>
    @Query("UPDATE session_index SET status='missing' WHERE id=:id")
    suspend fun markMissing(id: String)
    @Query("SELECT * FROM session_index ORDER BY last_active_time DESC, id DESC")
    fun observe(): Flow<List<SessionIndexEntity>>
    @Query("SELECT * FROM session_index ORDER BY last_active_time DESC, id DESC")
    suspend fun all(): List<SessionIndexEntity>
    @Query("SELECT * FROM session_index WHERE status='ok' AND pending_operation IS NOT NULL ORDER BY last_active_time DESC, id DESC")
    suspend fun operations(): List<SessionIndexEntity>
    @Query("SELECT * FROM session_index WHERE status='ok' AND pending_turn IS NOT NULL AND pending_operation IS NULL ORDER BY last_active_time DESC, id DESC")
    suspend fun pendingTurns(): List<SessionIndexEntity>
    @Query("DELETE FROM session_index WHERE id=:id")
    suspend fun remove(id: String)
    @Query("DELETE FROM session_index")
    suspend fun clear()
    @Insert suspend fun insertExecution(row: AgentExecution)
    @Query("SELECT * FROM agent_execution WHERE operation_id=:key")
    suspend fun execution(key: String): AgentExecution?
    @Query("SELECT * FROM agent_execution WHERE receipt IS NOT NULL")
    suspend fun receipts(): List<AgentExecution>
    @Query("UPDATE agent_execution SET receipt=NULL WHERE operation_id=:key")
    suspend fun releaseReceipt(key: String)
    @Query("DELETE FROM agent_execution WHERE session_id=:id AND receipt IS NULL")
    suspend fun removeExecuted(id: String)
    @Query("DELETE FROM agent_execution WHERE receipt IS NULL")
    suspend fun clearExecuted()
}
