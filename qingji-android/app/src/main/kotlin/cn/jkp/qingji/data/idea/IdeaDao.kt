package cn.jkp.qingji.data.idea

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface IdeaDao {
    @Query("SELECT * FROM idea WHERE id IN (:ids) AND is_deleted=0")
    fun forDeletion(ids: List<Long>): List<IdeaEntity>

    @Insert fun insert(idea: IdeaEntity): Long
    @Update fun update(idea: IdeaEntity): Int
    @Query("SELECT * FROM idea WHERE id = :id") fun find(id: Long): IdeaEntity?

    @Query("SELECT * FROM idea WHERE is_deleted = 0 ORDER BY occurred_time DESC, id DESC")
    fun observeActive(): Flow<List<IdeaEntity>>

    /** Exact substring search in content or title; instr avoids treating user input as LIKE wildcards. */
    @Query("SELECT * FROM idea WHERE is_deleted = 0 AND (instr(content, :query) > 0 OR instr(IFNULL(title, ''), :query) > 0) ORDER BY occurred_time DESC, id DESC")
    fun observeSearch(query: String): Flow<List<IdeaEntity>>

    @Query("SELECT COUNT(*) FROM idea WHERE is_deleted = 0") fun observeCount(): Flow<Int>

    @Query("UPDATE idea SET is_deleted = 1, delete_time = :token, update_time = :token WHERE id = :id AND is_deleted = 0")
    fun markDeleted(id: Long, token: Long): Int

    @Query("UPDATE idea SET is_deleted = 0, delete_time = NULL, update_time = :now WHERE id = :id AND is_deleted = 1 AND delete_time = :token")
    fun restore(id: Long, token: Long, now: Long): Int
}
