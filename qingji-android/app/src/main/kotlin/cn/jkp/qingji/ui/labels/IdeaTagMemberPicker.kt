package cn.jkp.qingji.ui.labels

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.idea.IdeaWithTags
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.KeyboardTap
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.theme.QingjiSpacing

/** 为标签挑选成员：只列还没带此标签的活跃想法，可搜索、多选。 */
@Composable
internal fun IdeaTagMemberPicker(
    candidates: List<IdeaWithTags>,
    busy: Boolean,
    onCancel: () -> Unit,
    onConfirm: (Set<Long>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    val chosen = selected.toSet()
    val keyword = query.trim()
    val filtered = remember(candidates, keyword) {
        if (keyword.isEmpty()) candidates
        else candidates.filter {
            it.idea.content.contains(keyword, ignoreCase = true) ||
                it.idea.title?.contains(keyword, ignoreCase = true) == true
        }
    }
    Column(modifier) {
        QingjiTopBar(title = "添加想法", navigation = { QingjiBackButton(onCancel) })
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal)
                .semantics { contentDescription = "搜索想法" }.dismissKeyboardOutside(),
            singleLine = true,
            placeholder = { Text("搜索想法", maxLines = 1) },
            leadingIcon = { QingjiIcon(ActionIcon.Search, size = 20.dp) },
            shape = RoundedCornerShape(14.dp),
        )
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = QingjiSpacing.PageHorizontal, top = 10.dp,
                end = QingjiSpacing.PageHorizontal, bottom = 12.dp,
            ),
        ) {
            if (filtered.isEmpty()) item {
                Text(
                    if (candidates.isEmpty()) "所有想法都已带此标签" else "没有匹配的想法",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
            items(filtered, key = { it.idea.id }) { item ->
                val checked = item.idea.id in chosen
                val title = item.idea.title?.takeIf { it.isNotBlank() } ?: item.idea.content.lineSequence().firstOrNull().orEmpty()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .keyboardTap(KeyboardTap.KeepAndExecute)
                        .toggleable(value = checked, role = Role.Checkbox, onValueChange = {
                            selected = if (checked) selected - item.idea.id else selected + item.idea.id
                        }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = checked, onCheckedChange = null)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            item.idea.content, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Button(
            onClick = { onConfirm(chosen) },
            enabled = !busy && chosen.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal, vertical = 12.dp).heightIn(min = 48.dp),
            shape = RoundedCornerShape(50),
        ) { Text(if (chosen.isEmpty()) "选择要添加的想法" else "添加 ${chosen.size} 条想法") }
    }
}
