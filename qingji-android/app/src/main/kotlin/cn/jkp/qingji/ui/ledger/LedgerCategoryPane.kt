package cn.jkp.qingji.ui.ledger

import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIconButton
import cn.jkp.qingji.ui.components.deletion.QingjiDeleteButton
import cn.jkp.qingji.ui.components.deletion.Selection
import cn.jkp.qingji.ui.components.deletion.Item
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.ledger.LedgerCategoryEntity
import cn.jkp.qingji.ui.components.QingjiChip
import cn.jkp.qingji.ui.components.QingjiSurface
import cn.jkp.qingji.ui.components.qingjiChipColors
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.DialogTitleWeight

/** 记账类别管理：新增、改名与删除；删除只影响以后使用，历史账目保留。 */
@Composable
internal fun LedgerCategoryPane(
    selection: Selection,
    categories: List<LedgerCategoryEntity>,
    busy: Boolean,
    onAddCategory: (name: String, onAdded: () -> Unit) -> Unit,
    onRenameCategory: (id: Long, name: String) -> Unit,
    onDeleteCategory: (id: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var categoryName by rememberSaveable { mutableStateOf("") }
    var renamingCategory by remember { mutableStateOf<LedgerCategoryEntity?>(null) }
    var categoryRename by remember { mutableStateOf("") }
    LazyColumn(modifier, contentPadding = PaddingValues(start = QingjiSpacing.PageHorizontal, top = QingjiSpacing.CardPadding, end = QingjiSpacing.PageHorizontal, bottom = QingjiSpacing.ListBottom), verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm)) {
        item { Text("记账类别", style = MaterialTheme.typography.titleMedium) }
        item {
            Text(
                "删除类别会保留历史账目；重新添加同名类别可恢复使用。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!selection.active) item {
            QingjiSurface(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = categoryName, onValueChange = { categoryName = it },
                        label = { Text("类别名称") },
                        modifier = Modifier.fillMaxWidth().dismissKeyboardOutside(),
                        singleLine = true,
                        enabled = !busy,
                        shape = RoundedCornerShape(12.dp),
                    )
                    Button(
                        onClick = { onAddCategory(categoryName) { categoryName = "" } },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(50),
                    ) { Text("添加类别") }
                }
            }
        }
        item { LedgerSectionHead("当前类别", Modifier.padding(top = 10.dp), trailing = "${categories.count { !it.isDeleted }} 个") }
        items(categories.filter { !it.isDeleted }, key = { it.id }) { category ->
            QingjiSurface(Modifier.fillMaxWidth().testTag("categoryRow-${category.id}")) {
                selection.Item(category.id, enabled = !busy, open = {}) {
                    Row(
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) {
                            QingjiChip(category.name, qingjiChipColors(category.name))
                        }
                        if (!selection.active) {
                            QingjiIconButton(ActionIcon.Edit, "修改类别：${category.name}", enabled = !busy) {
                                renamingCategory = category
                                categoryRename = category.name
                            }
                            QingjiDeleteButton("删除类别：${category.name}", enabled = !busy) {
                                onDeleteCategory(category.id)
                            }
                        }
                    }
                }
            }
        }
    }
    renamingCategory?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingCategory = null },
            title = { Text("修改类别名称", fontWeight = DialogTitleWeight) },
            text = {
                OutlinedTextField(
                    modifier = Modifier.dismissKeyboardOutside(),
                    value = categoryRename, onValueChange = { categoryRename = it },
                    label = { Text("类别名称") },
                    singleLine = true,
                    enabled = !busy,
                )
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.keyboardTap(),
                    onClick = {
                        val name = categoryRename
                        onRenameCategory(target.id, name)
                        renamingCategory = null
                    },
                    enabled = !busy && categoryRename.isNotBlank(),
                ) { Text("保存名称") }
            },
            dismissButton = { TextButton(onClick = { renamingCategory = null }, enabled = !busy) { Text("取消", fontWeight = SecondaryActionWeight) } },
        )
    }
}
