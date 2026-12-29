package cn.jkp.qingji.ui.ideas

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.AnnotatedString
import cn.jkp.qingji.data.idea.IdeaWithTags
import cn.jkp.qingji.domain.idea.ideaTimeLabel
import cn.jkp.qingji.ui.components.IdeaPreview
import cn.jkp.qingji.ui.components.PreviewTag
import java.time.ZoneId

@Composable
internal fun IdeaRow(item: IdeaWithTags, now: Long, zone: ZoneId, selected: Boolean) {
    IdeaPreview(
        ideaTimeLabel(item.idea.occurredTime, now, zone),
        item.tags.map { PreviewTag(it.name, if (it.tagDeleted) "（已删除）" else "") },
        AnnotatedString(item.idea.content),
        selected = selected,
        title = item.idea.title?.let(::AnnotatedString),
    )
}
