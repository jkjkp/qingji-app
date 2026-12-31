package cn.jkp.qingji.ui.components.labels

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * 改名与撞名合并的共享流程：管理网格与标签详情共用一份，空名或未改名不提交，
 * 撞到同名项时先弹合并确认，确认后把源项并入目标。
 */
@Stable
internal class LabelRenameFlow {
    var target by mutableStateOf<LabelItem?>(null)
        private set
    var text by mutableStateOf("")
        private set
    var merging by mutableStateOf<Pair<LabelItem, LabelItem>?>(null)
        private set

    fun request(item: LabelItem) {
        target = item
        text = item.name
    }

    fun update(value: String) { text = value }

    fun dismiss() { target = null }

    fun submit(items: List<LabelItem>, onRename: (id: Long, name: String) -> Unit) {
        val item = target ?: return
        target = null
        val next = text.trim()
        if (next.isEmpty() || next == item.name) return
        val conflict = items.firstOrNull { it.id != item.id && it.name == next }
        if (conflict != null) merging = item to conflict else onRename(item.id, next)
    }

    fun cancelMerge() { merging = null }

    fun confirmMerge(onMerge: (sourceId: Long, targetId: Long) -> Unit) {
        val pair = merging ?: return
        merging = null
        onMerge(pair.first.id, pair.second.id)
    }
}

@Composable
internal fun rememberLabelRenameFlow(): LabelRenameFlow = remember { LabelRenameFlow() }

/** 渲染改名输入框与合并确认；状态由 [flow] 持有，[items] 用于撞名检测。 */
@Composable
internal fun LabelRenameDialogs(
    flow: LabelRenameFlow,
    items: List<LabelItem>,
    busy: Boolean,
    texts: LabelPaneTexts,
    onRename: (id: Long, name: String) -> Unit,
    onMerge: (sourceId: Long, targetId: Long) -> Unit,
) {
    flow.target?.let {
        LabelNameDialog(
            title = texts.editDialogTitle,
            fieldLabel = texts.addLabel,
            value = flow.text,
            onValueChange = flow::update,
            confirmLabel = "保存名称",
            busy = busy,
            onDismiss = flow::dismiss,
            onSave = { flow.submit(items, onRename) },
        )
    }
    flow.merging?.let { (source, target) ->
        LabelMergeDialog(
            title = texts.mergeTitle,
            message = texts.mergeImpact(source.name, target.name, source.usage),
            busy = busy,
            onDismiss = flow::cancelMerge,
            onConfirm = { flow.confirmMerge(onMerge) },
        )
    }
}
