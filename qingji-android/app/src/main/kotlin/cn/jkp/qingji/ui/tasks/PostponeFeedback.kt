package cn.jkp.qingji.ui.tasks

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.deletion.DeleteController
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.headless.AutoDismissFeedback
import cn.jkp.qingji.ui.headless.swipeDownToDismiss

@Composable
internal fun BoxScope.PostponeFeedback(ui: TasksUiState, actions: TaskListActions, deletion: DeleteController) {
    val current = ui.notice
    val motion = QingjiDesign.motion
    val colors = QingjiDesign.colors
    val shapes = QingjiDesign.shapes
    val surface = QingjiDesign.surface
    val isDark = QingjiDesign.isDark
    AutoDismissFeedback(
        key = current,
        durationMillis = current?.durationMillis ?: 0L,
        hasIcons = current?.taskId != null,
        hasControls = current?.undo != null || current?.taskId != null,
        onDismiss = { if (ui.notice === current) ui.notice = null },
    )

    // 连续推迟只替换内容。即便文案相同，新对象也会重新计时并绑定自己的撤销操作。
    AnimatedContent(
        targetState = current, contentKey = { it != null },
        modifier = Modifier.align(Alignment.BottomCenter)
            .offset { IntOffset(0, -deletion.feedbackHeightPx) }.padding(16.dp),
        contentAlignment = Alignment.BottomCenter,
        transitionSpec = {
            ((fadeIn(tween(motion.enterDurationMs)) + slideInVertically(tween(motion.enterDurationMs)) { it / 5 }) togetherWith
                fadeOut(tween(motion.exitDurationMs))).using(null)
        },
        label = "推迟提示",
    ) { notice ->
        if (notice == null) return@AnimatedContent
        fun close() {
            if (ui.notice === notice) ui.notice = null
        }
        val borderColor = if (notice.isError) colors.feedbackError.copy(alpha = 0.55f) else colors.feedbackBorder
        Surface(
            shape = RoundedCornerShape(shapes.feedbackRadius),
            color = colors.feedbackBg,
            contentColor = colors.feedbackContent,
            border = BorderStroke(surface.cardBorderWidth, borderColor),
            shadowElevation = if (isDark) 2.dp else 6.dp,
            modifier = Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                dismiss { close(); true }
            }.swipeDownToDismiss(key = notice, onDismiss = ::close),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val view = if (notice.taskId == null) Modifier else Modifier.clickable(onClickLabel = "查看待办") {
                    if (ui.notice === notice) {
                        close()
                        ui.reveal = notice.taskId
                    }
                }
                Row(
                    Modifier.weight(1f, fill = false).then(view).heightIn(min = 48.dp)
                        .padding(start = 20.dp, end = if (notice.undo == null) 20.dp else 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (notice.isError) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .background(colors.feedbackError, CircleShape)
                                .testTag("postpone_feedback_error_dot"),
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(notice.message, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium)
                    if (notice.taskId != null) {
                        Spacer(Modifier.width(4.dp))
                        QingjiChevron(Modifier.size(14.dp), tint = LocalContentColor.current.copy(alpha = 0.65f))
                    }
                }
                if (notice.undo != null) {
                    Box(
                        Modifier.clickable(role = Role.Button) { actions.undo(notice) }
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .padding(start = 12.dp, end = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("撤销", color = colors.feedbackAction,
                            style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}
