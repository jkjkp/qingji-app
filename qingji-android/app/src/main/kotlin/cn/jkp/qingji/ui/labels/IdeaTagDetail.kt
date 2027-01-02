package cn.jkp.qingji.ui.labels

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.idea.IdeaTagEntity
import cn.jkp.qingji.data.idea.IdeaWithTags
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiChip
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.QingjiSurface
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.components.qingjiChipColors
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.theme.QingjiSpacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 标签详情：查看使用该标签的想法、移除成员，或多选加入新成员（对应微信「标签详情」）；点顶部标签可改名。 */
@Composable
internal fun IdeaTagDetail(
    tag: IdeaTagEntity,
    ideas: List<IdeaWithTags>,
    busy: Boolean,
    listState: LazyListState,
    onOpenIdea: (Long) -> Unit,
    onClose: () -> Unit,
    onRemoveIdea: (Long) -> Unit,
    onAddIdeas: (Set<Long>) -> Unit,
    onEditTag: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val members = remember(ideas, tag.id) { ideas.filter { item -> item.tags.any { it.tagId == tag.id } } }
    val candidates = remember(ideas, tag.id) { ideas.filter { item -> item.tags.none { it.tagId == tag.id } } }
    BackHandler(enabled = true) { if (picking) picking = false else onClose() }

    Column(modifier) {
        if (picking) {
            IdeaTagMemberPicker(
                candidates = candidates,
                busy = busy,
                onCancel = { picking = false },
                onConfirm = { ids -> picking = false; onAddIdeas(ids) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else {
            QingjiTopBar(title = "标签详情", navigation = { QingjiBackButton(onClose) })
            val zone = remember { ZoneId.systemDefault() }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(
                    start = QingjiSpacing.PageHorizontal, top = QingjiSpacing.GapMd,
                    end = QingjiSpacing.PageHorizontal, bottom = QingjiSpacing.ListBottom,
                ),
                verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // 顶部标签即改名入口：点击弹名称对话框，右侧小铅笔提示可编辑。
                        Row(
                            Modifier.heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(QingjiDesign.shapes.chipRadius))
                                .clickable(enabled = !busy, onClickLabel = "修改标签", onClick = onEditTag)
                                .testTag("tagDetailEdit"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            QingjiChip(tag.name, qingjiChipColors(tag.name))
                            QingjiIcon(
                                ActionIcon.Edit, null, size = 14.dp,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${members.size} 条想法",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (members.isEmpty()) item {
                    Text(
                        "还没有想法",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
                items(members, key = { it.idea.id }) { item ->
                    IdeaMemberRow(item, zone, busy,
                        onOpen = { onOpenIdea(item.idea.id) },
                        onRemove = { onRemoveIdea(item.idea.id) },
                    )
                }
                item {
                    OutlinedButton(
                        onClick = { picking = true },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 4.dp),
                        shape = RoundedCornerShape(50),
                    ) { Text("＋ 添加想法") }
                }
            }
        }
    }
}

@Composable
private fun IdeaMemberRow(item: IdeaWithTags, zone: ZoneId, busy: Boolean, onOpen: () -> Unit, onRemove: () -> Unit) {
    val title = item.idea.title?.takeIf { it.isNotBlank() }
    val time = remember(item.idea.occurredTime, zone) {
        Instant.ofEpochMilli(item.idea.occurredTime).atZone(zone).format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))
    }
    QingjiSurface(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().testTag("tagMember-${item.idea.id}")
                .clickable(enabled = !busy, onClickLabel = "查看想法详情", onClick = onOpen)
                .padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (title != null) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        item.idea.content, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        item.idea.content, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(time, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onRemove, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("移除") }
        }
    }
}
