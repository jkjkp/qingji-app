package cn.jkp.qingji.data.idea

import cn.jkp.qingji.domain.DeleteKind
import cn.jkp.qingji.data.database.deletionStore
import androidx.room.withTransaction
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.activity.ActivityAction
import cn.jkp.qingji.data.activity.ActivityRecorder
import cn.jkp.qingji.data.activity.ActivitySnapshot
import cn.jkp.qingji.data.activity.activityStamp
import cn.jkp.qingji.data.activity.change
import cn.jkp.qingji.data.activity.excerpt
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.idea.normalizeIdeaTitle
import cn.jkp.qingji.domain.idea.normalizeTagName
import cn.jkp.qingji.domain.idea.validateContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import cn.jkp.qingji.domain.activity.ActivityKind

data class IdeaInput(
    val content: String,
    val occurredTime: Long,
    val tagIds: Set<Long>,
    val newTags: List<String>,
    val title: String? = null,
)

data class IdeaWithTags(val idea: IdeaEntity, val tags: List<IdeaTagAssignment>)

/** Undo receipt: the idea id plus the delete token written in this deletion. */
data class DeletedIdea(val id: Long, val token: Long)

class IdeaRepository(
    internal val db: QingjiDatabase,
    internal val time: TimeProvider = SystemTimeProvider,
) {
    internal val ideas = db.ideas()
    internal val tags = db.ideaTags()
    private val activity = ActivityRecorder(db.activityEvents(), time)
    fun observeIdeas(query: String = ""): Flow<List<IdeaWithTags>> {
        val keyword = query.trim()
        val source = if (keyword.isEmpty()) ideas.observeActive() else ideas.observeSearch(keyword)
        return combine(source, tags.observeAssignments()) { list, assignments ->
            val byIdea = assignments.groupBy { it.ideaId }
            list.map { IdeaWithTags(it, byIdea[it.id].orEmpty()) }
        }
    }

    fun observeTags(): Flow<List<IdeaTagEntity>> = tags.observeAll()
    fun observeCount(): Flow<Int> = ideas.observeCount()

    /** 搜索结果点开时按 ID 重新读取；已删除的想法当作不存在。 */
    suspend fun findWithTags(id: Long): IdeaWithTags? = withContext(Dispatchers.IO) {
        val idea = ideas.find(id)?.takeIf { !it.isDeleted } ?: return@withContext null
        IdeaWithTags(idea, tags.assignments(id))
    }

    suspend fun save(id: Long?, input: IdeaInput): Long = saveWithTags(id, input).idea.id

    /** 编辑器以本次事务实际写入的记录和标签为准，避免提交后再查一次。 */
    internal suspend fun saveWithTags(id: Long?, input: IdeaInput): IdeaWithTags = db.withTransaction {
        validateContent(input.content)
        val old = id?.let { requireNotNull(ideas.find(it)) { "想法已不存在" } }
        require(old == null || !old.isDeleted) { "想法已删除" }
        val title = normalizeIdeaTitle(input.title)
        val now = time.nowMillis()
        val saved = if (old == null) {
            val newIdea = IdeaEntity(
                content = input.content, title = title, occurredTime = input.occurredTime,
                createTime = now, updateTime = now,
            )
            newIdea.copy(id = ideas.insert(newIdea))
        } else {
            old.copy(
                content = input.content, title = title, occurredTime = input.occurredTime,
                updateTime = maxOf(now, old.updateTime),
            ).also { check(ideas.update(it) == 1) }
        }
        val ideaId = saved.id

        val previous = tags.assignments(ideaId)
        val current = previous.map { it.tagId }.toSet()
        val desired = LinkedHashSet<Long>()
        input.tagIds.forEach { tagId ->
            val tag = requireNotNull(tags.find(tagId)) { "标签不存在" }
            // A deleted tag stays attached to history ideas but cannot be newly selected.
            require(!tag.isDeleted || tagId in current) { "标签已删除，请重新选择" }
            desired += tagId
        }
        input.newTags.forEach { raw ->
            val name = normalizeTagName(raw)
            val tag = tags.findName(name)
            val tagId = if (tag == null) {
                tags.insert(IdeaTagEntity(name = name, createTime = now, updateTime = now))
            } else if (tag.isDeleted) {
                tags.update(tag.copy(isDeleted = false, deleteTime = null, updateTime = now))
                tag.id
            } else {
                tag.id
            }
            desired += tagId
        }

        (desired - current).forEach { tagId ->
            val link = tags.findLink(ideaId, tagId)
            if (link == null) {
                tags.insertLink(
                    IdeaTagLinkEntity(ideaId = ideaId, tagId = tagId, createTime = now, updateTime = now),
                )
            } else if (link.isDeleted) {
                tags.updateLink(link.copy(isDeleted = false, deleteTime = null, updateTime = now))
            }
        }
        (current - desired).forEach { tagId ->
            tags.findLink(ideaId, tagId)?.let {
                tags.updateLink(it.copy(isDeleted = true, deleteTime = now, updateTime = now))
            }
        }
        val assigned = tags.assignments(ideaId)
        val changes = buildList {
            if (old == null) return@buildList
            change("标题", old.title, title)
            change("正文", old.content, input.content)
            change("时间", activityStamp(old.occurredTime), activityStamp(input.occurredTime))
            val added = assigned.filter { it.tagId !in current }
            val removed = previous.filter { it.tagId !in desired }
            if (added.isNotEmpty()) add("新增标签 " + added.joinToString("、") { it.name }.excerpt())
            if (removed.isNotEmpty()) add("移除标签 " + removed.joinToString("、") { it.name }.excerpt())
        }
        activity.record(ActivityKind.IDEA, if (old == null) ActivityAction.CREATE else ActivityAction.UPDATE,
            ideaId, ideaSnapshot(title, input.content, assigned, changes))
        IdeaWithTags(saved, assigned)
    }

    /** 有标题时标题作主行、正文作补充；无标题保持一致，旧活动快照可继续展示。 */
    private fun ideaSnapshot(
        title: String?, content: String, assigned: List<IdeaTagAssignment>, changes: List<String> = emptyList(),
    ) = ActivitySnapshot(
        (title ?: content).excerpt(),
        detail = title?.let { content.excerpt() }.orEmpty(),
        labels = assigned.take(4).map { it.name.excerpt(24) },
        changes = changes,
    )

    internal val deletions by lazy {
        db.deletionStore(
            DeleteKind.Idea, ideas::forDeletion, IdeaEntity::id,
            title = { it.title ?: it.content },
            impact = { "删除后将从想法列表和搜索结果中移除，保留标签。" },
            remove = { row, minimum -> deleteRow(row, minimum).token },
            restore = { id, token -> restoreRow(DeletedIdea(id, token)) },
        )
    }

    internal val labelDeletions by lazy {
        db.deletionStore(
            DeleteKind.Tag, tags::forDeletion, IdeaTagEntity::id, IdeaTagEntity::name,
            impact = { rows ->
                val used = if (rows.size == 1) "已关联 ${tags.activeIdeaCount(rows.single().id)} 条想法。" else ""
                "${used}保留历史想法及关联，新增时不再显示这些标签；可在标签管理右上角「更多选项」的「已删除标签」中恢复。"
            },
            remove = { row, minimum ->
                val token = maxOf(minimum, time.nowMillis(), Math.addExact(row.updateTime, 1))
                check(tags.update(row.copy(isDeleted = true, deleteTime = token, updateTime = token)) == 1)
                token
            },
            restore = ::restoreTagRow,
        )
    }

    suspend fun delete(id: Long): DeletedIdea = db.withTransaction {
        val old = requireNotNull(ideas.find(id)) { "想法已不存在" }
        require(!old.isDeleted) { "想法已删除" }
        deleteRow(old)
    }

    private fun deleteRow(old: IdeaEntity, minimum: Long = Long.MIN_VALUE): DeletedIdea {
        val id = old.id
        val token = maxOf(minimum, time.nowMillis(), Math.addExact(old.updateTime, 1))
        check(ideas.markDeleted(id, token) == 1)
        activity.record(ActivityKind.IDEA, ActivityAction.DELETE, id, ideaSnapshot(old.title, old.content, tags.assignments(id)))
        return DeletedIdea(id, token)
    }

    suspend fun restore(deleted: DeletedIdea) = db.withTransaction {
        restoreRow(deleted)
    }

    private fun restoreRow(deleted: DeletedIdea) {
        val old = requireNotNull(ideas.find(deleted.id)) { "想法已不存在" }
        require(old.isDeleted && old.deleteTime == deleted.token) { "此删除已失效" }
        check(ideas.restore(deleted.id, deleted.token, maxOf(time.nowMillis(), old.updateTime)) == 1)
        activity.undoDelete(ActivityKind.IDEA, deleted.id)
    }

    suspend fun addTag(rawName: String): Long = db.withTransaction {
        val name = normalizeTagName(rawName)
        val old = tags.findName(name)
        require(old == null || old.isDeleted) { "标签已存在" }
        val now = time.nowMillis()
        if (old == null) {
            tags.insert(IdeaTagEntity(name = name, createTime = now, updateTime = now))
        } else {
            tags.update(old.copy(isDeleted = false, deleteTime = null, updateTime = now))
            old.id
        }
    }

    suspend fun deleteTag(id: Long): Long = db.withTransaction {
        val old = requireNotNull(tags.find(id)) { "标签不存在" }
        require(!old.isDeleted) { "标签已删除" }
        val now = time.nowMillis()
        check(tags.update(old.copy(isDeleted = true, deleteTime = now, updateTime = now)) == 1)
        now
    }

    /** 原地改名：想法按 id 关联标签，历史想法与搜索会同步显示新名称。 */
    suspend fun renameTag(id: Long, rawName: String): Long = db.withTransaction {
        val name = normalizeTagName(rawName)
        val old = requireNotNull(tags.find(id)) { "标签不存在" }
        require(!old.isDeleted) { "标签已删除" }
        require(name != old.name) { "新名称与原名称相同" }
        require(tags.byName(name).none { it.id != id }) { "已有同名标签" }
        check(tags.update(old.copy(name = name, updateTime = time.nowMillis())) == 1)
        id
    }

    suspend fun restoreTag(id: Long, token: Long) = db.withTransaction {
        restoreTagRow(id, token)
    }

    private fun restoreTagRow(id: Long, token: Long) {
        val old = requireNotNull(tags.find(id)) { "标签不存在" }
        require(old.isDeleted && old.deleteTime == token) { "此删除已失效" }
        require(tags.byName(old.name).none { it.id != id && !it.isDeleted }) { "已有同名标签" }
        check(tags.update(old.copy(isDeleted = false, deleteTime = null, updateTime = time.nowMillis())) == 1)
    }

    suspend fun tagUsage(id: Long): Int = tags.activeIdeaCount(id)
}
