package cn.jkp.qingji.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign

@Composable
fun QingjiFilterChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(QingjiDesign.shapes.chipRadius)
    FilterChip(
        selected = selected, onClick = onClick, modifier = modifier.heightIn(min = 48.dp),
        label = { Text(text) }, shape = shape,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.surface, labelColor = colors.onSurfaceVariant,
            selectedContainerColor = colors.primary, selectedLabelColor = colors.onPrimary,
        ),
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant),
    )
}
