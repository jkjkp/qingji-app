package cn.jkp.qingji.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.R
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiBarTitle
import cn.jkp.qingji.ui.components.QingjiIconButton
import cn.jkp.qingji.ui.theme.QingjiSpacing

/** 单行极简顶栏：左侧历史图标与可点会话标题，右侧纯线性新对话图标；仅滚动后淡入细分隔线。 */
@Composable
internal fun ChatTopBar(
    title: String,
    busy: Boolean,
    listState: LazyListState,
    onOpenHistory: () -> Unit,
    onNewChat: () -> Unit,
) {
    val showTopDivider by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 }
    }
    val dividerAlpha by animateFloatAsState(if (showTopDivider) 1f else 0f, label = "chat-top-divider")
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = QingjiSpacing.TopBarHeight).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(
            enabled = !busy,
            onClick = onOpenHistory,
            modifier = Modifier.semantics { contentDescription = "选择对话" },
        ) {
            Icon(
                painterResource(R.drawable.ic_history),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = !busy) { onOpenHistory() }
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            QingjiBarTitle(title, maxLines = 1)
        }
        QingjiIconButton(ActionIcon.NewChat, "新对话", enabled = !busy, onClick = onNewChat)
    }
    HorizontalDivider(
        modifier = Modifier.graphicsLayer { alpha = dividerAlpha },
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}
