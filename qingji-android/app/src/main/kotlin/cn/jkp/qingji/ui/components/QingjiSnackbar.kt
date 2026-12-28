package cn.jkp.qingji.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign

/** 全主题深浅自适应轻提示宿主，与推迟/删除底部胶囊共用反馈 Token，避免深色模式回落到默认亮白条。 */
@Composable
internal fun QingjiSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val colors = QingjiDesign.colors
    val shapes = QingjiDesign.shapes
    val surface = QingjiDesign.surface
    val elevation = if (QingjiDesign.isDark) 2.dp else 6.dp
    SnackbarHost(hostState = hostState, modifier = modifier) { data ->
        val actionLabel = data.visuals.actionLabel
        Surface(
            shape = RoundedCornerShape(shapes.feedbackRadius),
            color = colors.feedbackBg,
            contentColor = colors.feedbackContent,
            border = BorderStroke(surface.cardBorderWidth, colors.feedbackBorder),
            shadowElevation = elevation,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .padding(
                        start = 20.dp,
                        end = if (actionLabel == null) 20.dp else 8.dp,
                        top = 8.dp,
                        bottom = 8.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = data.visuals.message,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (actionLabel != null) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = { data.performAction() },
                        colors = ButtonDefaults.textButtonColors(contentColor = colors.feedbackAction),
                    ) { Text(actionLabel) }
                }
            }
        }
    }
}
