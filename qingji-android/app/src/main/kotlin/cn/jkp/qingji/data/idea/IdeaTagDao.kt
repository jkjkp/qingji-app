package cn.jkp.qingji.data.idea

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** A tag attached to an idea. Deleted tags stay visible on history ideas. */
data class IdeaTagAssignment(
    val ideaId: Long,
    val tagId: Long,
    val name: String,
    val tagDeleted: Boolean,
)

@Dao
interface IdeaTagDao {
    @Query("SELECT * FROM idea_tag WHERE id IN (:ids) AND is_deleted=0")
    fun forDeletion(ids: List<Long>): List<IdeaTagEntity>

    @Query("SELECT * FROM idea_tag ORDER BY id") fun observeAll(): Flow<List<IdeaTagEntity>>
    @Query("SELECT * FROM idea_tag WHERE id = :id") fun find(id: Long): IdeaTagEntity?
    @Query("SELECT * FROM idea_tag WHERE name = :name ORDER BY is_deleted, id LIMIT 1") fun findName(name: String): IdeaTagEntity?
    @Query("SELECT * FROM idea_tag WHERE name = :name") fun byName(name: String): List<IdeaTagEntity>
    @Query("""SELECT COUNT(*) FROM idea_tag_link l JOIN idea i ON i.id = l.idea_id
        WHERE l.tag_id = :id AND l.is_deleted = 0 AND i.is_deleted = 0""") fun activeIdeaCount(id: Long): Int
    @Insert fun insert(tag: IdeaTagEntity): Long
    @Update fun update(tag: IdeaTagEntity): Int

    @Query("""SELECT l.idea_id AS ideaId, t.id AS tagId, t.name AS name, t.is_deleted AS tagDeleted
        FROM idea_tag_link l JOIN idea_tag t ON t.id = l.tag_id
        WHERE l.is_deleted = 0 ORDER BY t.id""")
    fun observeAssignments(): Flow<List<IdeaTagAssignment>>

    @Query("SELECT * FROM idea_tag_link WHERE idea_id = :ideaId AND is_deleted = 0 ORDER BY tag_id")
    fun activeLinks(ideaId: Long): List<IdeaTagLinkEntity>

    /** 单条想法的标签，供搜索结果按 ID 打开编辑器时复用。 */
    @Query("""SELECT l.idea_id AS ideaId, t.id AS tagId, t.name AS name, t.is_deleted AS tagDeleted
        FROM idea_tag_link l JOIN idea_tag t ON t.id = l.tag_id
        WHERE l.idea_id = :ideaId AND l.is_deleted = 0 ORDER BY t.id""")
    fun assignments(ideaId: Long): List<IdeaTagAssignment>

    @Query("SELECT * FROM idea_tag_link WHERE idea_id = :ideaId AND tag_id = :tagId LIMIT 1")
    fun findLink(ideaId: Long, tagId: Long): IdeaTagLinkEntity?

    @Insert fun insertLink(link: IdeaTagLinkEntity): Long
    @Update fun updateLink(link: IdeaTagLinkEntity): Int

    @Query("SELECT * FROM idea_tag_link WHERE tag_id = :tagId") fun linksOfTag(tagId: Long): List<IdeaTagLinkEntity>
    @Query("DELETE FROM idea_tag_link WHERE tag_id = :tagId") fun deleteLinksOfTag(tagId: Long): Int
    @Query("DELETE FROM idea_tag WHERE id = :id") fun deleteTagRow(id: Long): Int
}
