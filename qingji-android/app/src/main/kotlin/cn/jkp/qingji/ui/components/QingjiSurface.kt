package cn.jkp.qingji.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign

@Composable
fun QingjiSurface(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surface, content: @Composable () -> Unit) {
    QingjiDesign.components.CardContainer(modifier = modifier, color = color, content = content)
}
