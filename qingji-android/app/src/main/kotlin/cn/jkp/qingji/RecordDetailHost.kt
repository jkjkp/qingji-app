package cn.jkp.qingji

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cn.jkp.qingji.ui.ideas.IdeaScreen
import cn.jkp.qingji.ui.ledger.LedgerScreen
import cn.jkp.qingji.ui.navigation.RecordTarget
import cn.jkp.qingji.ui.tasks.TaskSearchDetail

/**
 * 统一记录详情宿主：对话引用跳转、搜索结果跳转与深链共用同一份装配，
 * 各功能页只通过 [RecordTarget] 表达目标，不互相导入详情页。
 */
@Composable
fun RecordDetailHost(
    target: RecordTarget,
    modifier: Modifier = Modifier,
    onClose: () -> Unit = {},
    manual: Boolean = false,
) {
    val contentModifier = modifier.fillMaxSize()
    when (target) {
        is RecordTarget.Task -> TaskSearchDetail(target.id, onClose, contentModifier, manual)
        is RecordTarget.Ledger -> LedgerScreen(contentModifier, openEntryId = target.id, onClose = onClose, manual = manual)
        is RecordTarget.Idea -> IdeaScreen(contentModifier, openIdeaId = target.id, onClose = onClose)
    }
}
