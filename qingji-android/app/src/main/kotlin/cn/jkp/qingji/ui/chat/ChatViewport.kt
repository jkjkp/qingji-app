package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.QingjiSnackbarHost
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.isDarkScheme
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** 最后一个锚点位于整条回复之后，长消息只露出开头时仍可直接跳到末尾。 */
@Composable
internal fun MessageViewport(
    list: LazyListState,
    hasMessages: Boolean,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
    followsLatest: Boolean = false,
    jump: (() -> Unit)? = null,
    snackbar: SnackbarHostState? = null,
    content: LazyListScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val bottomPaddingPx = with(density) { (bottomInset + ViewportBottomPadding).roundToPx() }
    val thresholdPx = with(density) { BackToLatestThreshold.roundToPx() }
    Box(modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomInset + ViewportBottomPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content()
            if (hasMessages) item(key = "chat-end") { Spacer(Modifier.height(1.dp)) }
        }
        // 箭头只看几何距离与跟随意图，不裸用 canScrollForward，避免视口缩放时闪现。
        val away by produceState(false, list, bottomPaddingPx, thresholdPx) {
            val geometry = TailGeometry()
            snapshotFlow { list.layoutInfo to list.canScrollForward }.collect { (info, forward) ->
                value = geometry.distance(info, bottomPaddingPx, forward) > thresholdPx
            }
        }
        val showBackToLatest = jump != null || (hasMessages && !followsLatest && away)
        val dark = isDarkScheme()
        val buttonBorder = if (dark) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
            else MaterialTheme.colorScheme.outlineVariant
        val interaction = remember { MutableInteractionSource() }
        // 48dp 触控区底边对齐含外边距的输入槽顶部，内部 40dp 视觉圆盘与胶囊白底上沿净距恰好 12dp。
        AnimatedVisibility(
            visible = showBackToLatest,
            enter = fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.92f),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = QingjiSpacing.PageHorizontal, bottom = bottomInset),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = "回到最新",
                        onClick = {
                            if (jump != null) jump() else scope.launch {
                                list.animateScrollToItem((list.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
                            }
                        },
                    )
                    .semantics { contentDescription = "回到最新" },
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier.size(40.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, buttonBorder),
                    shadowElevation = 2.dp,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize().indication(interaction, ripple()),
                        contentAlignment = Alignment.Center,
                    ) {
                        QingjiIcon(ActionIcon.Latest, size = 20.dp, tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
        if (snackbar != null) {
            QingjiSnackbarHost(
                hostState = snackbar,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomInset + if (showBackToLatest) 56.dp else 8.dp),
            )
        }
    }
}
