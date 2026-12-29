package cn.jkp.qingji.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.barAction
import cn.jkp.qingji.ui.theme.barTitle

@Composable
fun QingjiTopBar(
    title: String,
    modifier: Modifier = Modifier,
    navigation: @Composable (() -> Unit)? = null,
    titleStyle: TextStyle = MaterialTheme.typography.barTitle,
    horizontalPadding: Dp = QingjiSpacing.PageHorizontal,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = QingjiSpacing.TopBarHeight)
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
    ) {
        navigation?.invoke()
        QingjiBarTitle(title, Modifier.weight(1f), textStyle = titleStyle)
        actions()
    }
}

@Composable
internal fun QingjiBarTitle(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 2,
    textStyle: TextStyle = MaterialTheme.typography.barTitle,
) {
    Text(
        text, modifier.semantics { heading() },
        style = textStyle, color = MaterialTheme.colorScheme.onSurface,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun QingjiBarAction(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textStyle: TextStyle = MaterialTheme.typography.barAction,
    contentColor: Color = Color.Unspecified,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        contentPadding = PaddingValues(horizontal = QingjiSpacing.GapSm, vertical = QingjiSpacing.GapXs),
        colors = if (contentColor == Color.Unspecified) ButtonDefaults.textButtonColors()
        else ButtonDefaults.textButtonColors(contentColor = contentColor),
    ) {
        Text(label, style = textStyle)
    }
}
