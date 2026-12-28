package cn.jkp.qingji.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.designsystem.primitives.EntryTileStyleTone
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.smallMetadata

/** Pastel pairs for tile icon blocks; rendered by the active design system override. */
enum class QingjiTileTone { Peach, Lavender }

/**
 * Square entry tile: delegates rendering to the active design system so Classic keeps pastel
 * white cards while Dawn upgrades seamlessly to gradient Bento tiles without changing layout.
 */
@Composable
fun QingjiTile(
    title: String,
    lines: List<String>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    tone: QingjiTileTone = QingjiTileTone.Peach,
) {
    val styleTone = if (tone == QingjiTileTone.Peach) EntryTileStyleTone.Peach else EntryTileStyleTone.Lavender
    QingjiDesign.components.EntryTile(
        title = title,
        lines = lines,
        onClick = onClick,
        modifier = modifier,
        icon = icon?.let { resId ->
            { tint -> Icon(painterResource(resId), contentDescription = null, tint = tint, modifier = Modifier.size(18.dp)) }
        },
        tone = styleTone,
        chevron = { QingjiChevron(Modifier.size(14.dp)) },
    )
}

/** Muted section label followed by the hairline the prototype draws after it. */
@Composable
fun QingjiSectionHead(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text, style = MaterialTheme.typography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.weight(1f).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
        trailing?.let {
            Text(it, style = MaterialTheme.typography.smallMetadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
