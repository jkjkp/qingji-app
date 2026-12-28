package cn.jkp.qingji.ui.mine

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.R
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.theme.QingjiSpacing

@Composable
internal fun MineEntryRow(title: String, subtitle: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                        icon: Int = R.drawable.ic_settings) {
    val surface = QingjiDesign.surface
    val shapes = QingjiDesign.shapes
    Surface(
        onClick = onClick, modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(shapes.groupCardRadius),
        color = MaterialTheme.colorScheme.surface.copy(alpha = surface.cardAlpha),
        border = BorderStroke(surface.cardBorderWidth, surface.cardBorderColor),
        shadowElevation = surface.cardElevation,
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp)
                .padding(horizontal = QingjiSpacing.CardPadding, vertical = QingjiSpacing.CompactRowVertical),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(10.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                MutedText(subtitle, MaterialTheme.typography.bodySmall)
            }
            QingjiChevron(Modifier.size(14.dp))
        }
    }
}

@Composable
internal fun MutedText(text: String, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    Text(text, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
