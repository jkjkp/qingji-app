package cn.jkp.qingji.ui.search

import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.components.KeyboardTap
import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIconButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiChipColors
import androidx.compose.ui.semantics.Role
import cn.jkp.qingji.ui.theme.QingjiSpacing

@Composable
internal fun ScopedSearchBar(
    state: TextFieldState,
    focusRequester: FocusRequester,
    onBack: () -> Unit,
    onSubmit: () -> Unit,
    placeholder: String,
) {
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = QingjiSpacing.PageHorizontal, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        QingjiBackButton(onBack)
        val colors = MaterialTheme.colorScheme
        val style = MaterialTheme.typography.bodyLarge
        BasicTextField(
            state = state,
            modifier = Modifier.weight(1f).focusRequester(focusRequester).testTag("searchInput")
                .dismissKeyboardOutside().background(colors.surface, RoundedCornerShape(50)),
            textStyle = style.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { onSubmit() },
            decorator = { input ->
                Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        if (state.text.isEmpty()) Text(placeholder, color = colors.onSurfaceVariant,
                            style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        input()
                    }
                    if (state.text.isNotEmpty()) QingjiIconButton(ActionIcon.Close, "清空关键词",
                        modifier = Modifier.keyboardTap(KeyboardTap.KeepAndExecute), onClick = { state.clearText() })
                    else Spacer(Modifier.width(12.dp))
                }
            }
        )
    }
}

@Composable
internal fun SearchShortcut(label: String, colors: QingjiChipColors? = null, onClick: () -> Unit) {
    Box(Modifier.widthIn(min = 48.dp, max = 220.dp).heightIn(min = 48.dp).keyboardTap()
        .clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, modifier = Modifier.background(
            colors?.container ?: MaterialTheme.colorScheme.surface,
            RoundedCornerShape(50),
        ).padding(horizontal = 14.dp, vertical = 7.dp),
            color = colors?.content ?: MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 被条件限制的类型置灰，点击后询问是否移除不兼容条件。 */
@Composable
internal fun SearchKindTabs(
    selected: Set<SearchKind>,
    blocked: Set<SearchKind>,
    onSelect: (SearchKind?) -> Unit,
    onBlocked: (SearchKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = QingjiSpacing.PageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            KindTab("全部", selected.isEmpty(), false) { onSelect(null) }
            SearchKind.entries.forEach { kind ->
                val isBlocked = kind in blocked
                KindTab(kind.label, selected == setOf(kind), isBlocked) {
                    if (isBlocked) onBlocked(kind) else onSelect(kind)
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
    }
}

/** 分类是单选路由层，用文字下划线标签，与待办页三标签同一语言，不再和筛选共用胶囊。 */
@Composable
private fun KindTab(label: String, selected: Boolean, blocked: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .keyboardTap(if (blocked) KeyboardTap.DismissAndExecute else KeyboardTap.KeepAndExecute)
            .alpha(if (blocked) 0.4f else 1f)
            .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .then(
                if (!selected) Modifier else Modifier.drawBehind {
                    val y = size.height - 1.25.dp.toPx()
                    drawLine(colors.onSurface, Offset(0f, y), Offset(size.width, y), 2.5.dp.toPx())
                },
            )
            .padding(top = 12.dp, bottom = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, style = MaterialTheme.typography.titleMedium,
            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/** 查询中保留旧列表时，用一条细进度条说明结果正在更新；叠加在内容区顶部，不参与布局高度。 */
@Composable
internal fun RefreshIndicator(visible: Boolean, modifier: Modifier = Modifier) {
    if (visible) LinearProgressIndicator(modifier.fillMaxWidth().height(2.dp), color = MaterialTheme.colorScheme.primary)
}
