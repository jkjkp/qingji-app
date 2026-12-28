package cn.jkp.qingji.ui.tasks

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.theme.QingjiRadius
import cn.jkp.qingji.ui.theme.QingjiSpacing

/** 仅提示、不阻止保存的冲突说明，使用与设置页提醒横幅一致的错误容器样式。 */
@Composable
internal fun ConflictNotice(text: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(QingjiRadius.Sm),
        color = colors.errorContainer.copy(alpha = 0.45f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = QingjiSpacing.GapMd, vertical = QingjiSpacing.GapSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QingjiIcon(ActionIcon.Warning, size = 18.dp, tint = colors.error)
            Spacer(Modifier.width(QingjiSpacing.GapSm))
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error,
            )
        }
    }
}
