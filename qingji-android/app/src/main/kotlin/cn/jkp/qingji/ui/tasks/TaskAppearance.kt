package cn.jkp.qingji.ui.tasks

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.theme.QingjiTheme

/** 强调绿（勾选完成、重复标记、推迟动作），由当前设计系统语义色提供。 */
@Composable
internal fun accentGreen(): Color = QingjiDesign.colors.accentSuccess

/** 「已完成」标签的暗淡色。 */
@Composable
internal fun dimText(): Color = QingjiDesign.colors.dimText

@Preview(showBackground = true, widthDp = 375, heightDp = 760)
@Composable
private fun TasksLightPreview() { QingjiTheme { TasksScreen(remember { TasksState() }) } }

@Preview(showBackground = true, widthDp = 375, heightDp = 760)
@Composable
private fun TasksDarkPreview() { QingjiTheme(darkTheme = true) { TasksScreen(remember { TasksState() }) } }
