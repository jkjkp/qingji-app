package cn.jkp.qingji.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.designsystem.tokens.ChartPalette

@Composable
internal fun AnalysisBar(
    label: String, amount: String, secondary: String?, fraction: Float, color: Color,
    tag: String, enabled: Boolean = true, amountColor: Color = color, onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(4.dp)
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)
        .then(if (onClick == null) Modifier else Modifier.clickable(enabled, onClickLabel = "查看账目", onClick = onClick)),
        verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                secondary?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                QingjiAmount(amount, MaterialTheme.typography.labelLarge, amountColor)
            }
        }
        Box(Modifier.fillMaxWidth().height(6.dp).clip(shape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = ChartPalette.TrackAlpha))) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(color, shape))
        }
    }
}
