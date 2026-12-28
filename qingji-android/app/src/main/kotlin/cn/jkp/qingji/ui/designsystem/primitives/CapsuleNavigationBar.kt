package cn.jkp.qingji.ui.designsystem.primitives

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.theme.QingjiRadius

/**
 * 悬浮胶囊底栏：距底部安全区上方 8dp、左右各留 16dp 的全圆角容器，
 * 选中项为内嵌全圆角胶囊配主色图标文字，切换沿用单一滑动胶囊避免闪烁。
 * 触控区为整槽位且不低于 48dp 高；字号放大时条高随内容增长，保持全圆角不裁切。
 */
@Composable
fun CapsuleNavigationBar(
    items: List<NavBarItemData>,
    modifier: Modifier = Modifier,
    trackColor: Color,
    pillColor: Color,
    pillBorderColor: Color,
    borderColor: Color,
    selectedContentColor: Color,
    unselectedContentColor: Color,
    shadowElevation: Dp = 4.dp,
) {
    val selectedIndex = items.indexOfFirst { it.selected }.coerceAtLeast(0)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        shape = CircleShape,
        color = trackColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = shadowElevation,
    ) {
        EqualWidthSlidingPillRow(
            itemCount = items.size,
            selectedIndex = selectedIndex,
            pillColor = pillColor,
            pillRadius = QingjiRadius.Pill,
            pillBorderColor = pillBorderColor,
            spacing = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
                .selectableGroup(),
        ) {
            items.forEach { item ->
                val contentColor by animateColorAsState(
                    targetValue = if (item.selected) selectedContentColor else unselectedContentColor,
                    animationSpec = tween(durationMillis = 150),
                    label = "capsuleNavTint",
                )
                val interaction = remember(item.label) { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .selectable(
                            selected = item.selected,
                            interactionSource = interaction,
                            indication = null,
                            onClick = item.onClick,
                            role = Role.Tab,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CompositionLocalProvider(LocalContentColor provides contentColor) {
                        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { item.icon() }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.label,
                        color = contentColor,
                        maxLines = 1,
                        fontWeight = if (item.selected) FontWeight.Medium else FontWeight.Normal,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}
