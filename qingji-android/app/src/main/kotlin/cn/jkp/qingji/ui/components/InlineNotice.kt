package cn.jkp.qingji.ui.components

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
import cn.jkp.qingji.ui.theme.QingjiRadius
import cn.jkp.qingji.ui.theme.QingjiSpacing

/** 会影响多条记录的后果说明：用中性容器与警示图标承载，不再压成灰色小字。 */
@Composable
fun InlineNotice(text: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(QingjiRadius.Sm),
        color = colors.surfaceVariant.copy(alpha = 0.8f),
        contentColor = colors.onSurface,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = QingjiSpacing.GapMd, vertical = QingjiSpacing.GapSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QingjiIcon(ActionIcon.Warning, null, size = 18.dp, tint = colors.onSurfaceVariant)
            Spacer(Modifier.width(QingjiSpacing.GapSm))
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
        }
    }
}
