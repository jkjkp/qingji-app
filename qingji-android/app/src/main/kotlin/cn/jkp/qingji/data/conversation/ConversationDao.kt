package cn.jkp.qingji.data.conversation

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT COUNT(*) FROM capture_queue WHERE status='pending'")
    fun pendingCount(): Flow<Int>
    @Query("SELECT id FROM capture_queue WHERE status='pending'")
    suspend fun pendingIds(): List<Long>
    @Insert suspend fun enqueue(row: CaptureQueueEntity): Long
    @Query("SELECT * FROM capture_queue WHERE status='pending' ORDER BY id")
    fun queue(): Flow<List<CaptureQueueEntity>>
    @Query("UPDATE capture_queue SET status=:status,fail_reason=:reason,update_time=:now WHERE id=:id")
    suspend fun captureStatus(id: Long,status: String,reason: String?,now: Long)
    @Query("DELETE FROM capture_queue WHERE source='chat'") suspend fun clearChatQueue()
    @Query("DELETE FROM capture_queue WHERE id IN (:ids)") suspend fun deleteCapture(ids: List<Long>)
}
