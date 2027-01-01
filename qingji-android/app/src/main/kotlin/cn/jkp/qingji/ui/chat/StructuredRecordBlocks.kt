package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.recordList
import cn.jkp.qingji.domain.structured.referenceRecord
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

/** 记录列表默认只读；提供回调时整行可点，交给上层按真实记录打开。 */
@Composable
internal fun RecordListBlock(view: CatalogView, onOpen: ((String, Long) -> Unit)?) {
    val records = recordList(view) ?: return
    if (records.isEmpty()) {
        DataCard {
            Text("暂无记录", style = MaterialTheme.typography.metadata,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("structured-record-empty"))
        }
        return
    }
    // 明细默认只露三条，避免整段回答被记录铺满；展开后仍在消息内，不新增跳转。
    var expanded by rememberSaveable { mutableStateOf(false) }
    val visible = if (expanded) records else records.take(RECORD_PREVIEW)
    DataCard {
        Column(Modifier.fillMaxWidth().testTag("structured-record-list")) {
            visible.forEachIndexed { index, record ->
                val base = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                val clickable = if (onOpen == null) base else base
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onOpen(record.kind, record.id) }
                Column(clickable.padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(record.title, style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    record.subtitle?.let {
                        Text(it, style = MaterialTheme.typography.metadata,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (index < visible.lastIndex) {
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            if (records.size > RECORD_PREVIEW) DisableSelection {
                TextButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("structured-record-more"),
                ) {
                    Text(if (expanded) "收起" else "展开全部 ${records.size} 条", fontWeight = SecondaryActionWeight)
                }
            }
        }
    }
}

/** 记录列表默认展示条数；超出部分由“展开全部”按需显示。 */
private const val RECORD_PREVIEW = 3

/** 单条引用只显示标题；记录不存在时给只读失效提示，不猜目标。 */
@Composable
internal fun ReferenceBlock(view: CatalogView, onOpen: ((String, Long) -> Unit)?) {
    val record = referenceRecord(view)
    if (record == null) {
        Text("引用已失效", style = MaterialTheme.typography.metadata,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("structured-reference-missing"))
        return
    }
    val base = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    val clickable = if (onOpen == null) base else base
        .clip(RoundedCornerShape(8.dp))
        .clickable { onOpen(record.kind, record.id) }
    Row(clickable.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(record.title, style = MaterialTheme.typography.bodyLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (onOpen != null) QingjiChevron(Modifier.size(20.dp))
    }
}
