package cn.jkp.qingji.data.idea

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 每个标签当前关联的未删除想法数，供标签管理页与详情页显示。 */
fun IdeaRepository.observeTagUsage(): Flow<Map<Long, Int>> =
    observeIdeas().map { list -> list.flatMap { it.tags }.groupingBy { it.tagId }.eachCount() }

/** 给选中的想法批量添加一个或多个标签；已删除的旧关联按原 link 恢复，整个过程同一事务。 */
suspend fun IdeaRepository.addTagsToIdeas(tagIds: Collection<Long>, ideaIds: Collection<Long>) {
    if (tagIds.isEmpty() || ideaIds.isEmpty()) return
    db.withTransaction {
        val now = time.nowMillis()
        val activeTags = tagIds.distinct().map { tagId ->
            val tag = requireNotNull(tags.find(tagId)) { "标签不存在" }
            require(!tag.isDeleted) { "此标签已删除" }
            tag
        }
        ideaIds.forEach { ideaId ->
            requireNotNull(ideas.find(ideaId)?.takeIf { !it.isDeleted }) { "想法不存在或已删除" }
        }
        activeTags.forEach { tag ->
            ideaIds.forEach { ideaId ->
                val link = tags.findLink(ideaId, tag.id)
                when {
                    link == null -> tags.insertLink(
                        IdeaTagLinkEntity(ideaId = ideaId, tagId = tag.id, createTime = now, updateTime = now),
                    )
                    link.isDeleted -> tags.updateLink(link.copy(isDeleted = false, deleteTime = null, updateTime = now))
                }
            }
        }
    }
}

suspend fun IdeaRepository.addTagToIdeas(tagId: Long, ideaIds: Collection<Long>) =
    addTagsToIdeas(listOf(tagId), ideaIds)

/** 批量解除标签与想法的关联；不删除标签本身。 */
suspend fun IdeaRepository.removeTagFromIdeas(tagId: Long, ideaIds: Collection<Long>) {
    if (ideaIds.isEmpty()) return
    db.withTransaction {
        val now = time.nowMillis()
        ideaIds.forEach { ideaId ->
            val link = tags.findLink(ideaId, tagId)
            if (link != null && !link.isDeleted) {
                tags.updateLink(link.copy(isDeleted = true, deleteTime = now, updateTime = now))
            }
        }
    }
}

/** 把源标签并入目标标签：同一条想法两边都有时只留目标关联，源标签随同软删除。 */
suspend fun IdeaRepository.mergeTag(sourceId: Long, targetId: Long) {
    require(sourceId != targetId) { "不能合并到自身" }
    db.withTransaction {
        val source = requireNotNull(tags.find(sourceId)) { "标签不存在" }
        val target = requireNotNull(tags.find(targetId)) { "标签不存在" }
        require(!source.isDeleted) { "标签已删除" }
        require(!target.isDeleted) { "目标标签已删除" }
        val now = time.nowMillis()
        val existing = tags.linksOfTag(targetId).associateBy { it.ideaId }
        tags.linksOfTag(sourceId).filter { !it.isDeleted }.forEach { link ->
            val other = existing[link.ideaId]
            when {
                other == null -> tags.updateLink(link.copy(tagId = targetId, updateTime = now))
                other.isDeleted -> {
                    tags.updateLink(other.copy(isDeleted = false, deleteTime = null, updateTime = now))
                    tags.updateLink(link.copy(isDeleted = true, deleteTime = now, updateTime = now))
                }
                else -> tags.updateLink(link.copy(isDeleted = true, deleteTime = now, updateTime = now))
            }
        }
        check(tags.update(source.copy(isDeleted = true, deleteTime = now, updateTime = now)) == 1)
    }
}

/** 从「已删除」区恢复标签；同名标签仍在使用时拒绝，避免出现两个有效同名标签。 */
suspend fun IdeaRepository.restoreDeletedTag(id: Long) {
    db.withTransaction {
        val old = requireNotNull(tags.find(id)) { "标签不存在" }
        require(old.isDeleted) { "标签未删除" }
        require(tags.byName(old.name).none { it.id != id && !it.isDeleted }) { "已有同名标签" }
        check(tags.update(old.copy(isDeleted = false, deleteTime = null, updateTime = time.nowMillis())) == 1)
    }
}

/** 彻底清除已删除的标签及其全部关联，历史想法上不再显示该标签，不可恢复。 */
suspend fun IdeaRepository.purgeTag(id: Long) {
    db.withTransaction {
        val old = requireNotNull(tags.find(id)) { "标签不存在" }
        require(old.isDeleted) { "只能彻底清除已删除的标签" }
        tags.deleteLinksOfTag(id)
        check(tags.deleteTagRow(id) == 1)
    }
}
