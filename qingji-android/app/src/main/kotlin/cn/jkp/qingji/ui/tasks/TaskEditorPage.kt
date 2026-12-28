package cn.jkp.qingji.ui.tasks

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.keyboardTap

/** 全屏待办详情与编辑页：字段可滚动，保存固定在页面底部并与键盘避让。 */
@Composable
internal fun TaskEditorPage(
    modifier: Modifier,
    onBack: () -> Unit,
    footer: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onBack)
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().imePadding()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().keyboardTap().verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
            Box(
                Modifier.fillMaxWidth().keyboardTap().padding(horizontal = 24.dp)
                    .padding(top = 8.dp, bottom = 16.dp),
            ) { footer() }
        }
    }
}
