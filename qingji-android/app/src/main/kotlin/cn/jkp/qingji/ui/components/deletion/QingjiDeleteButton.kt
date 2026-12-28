package cn.jkp.qingji.ui.components.deletion

import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIcon
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun QingjiDeleteButton(
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) {
        DeleteIcon(description)
    }
}

@Composable
internal fun DeleteMenuItem(modifier: Modifier = Modifier, label: String = "删除", onClick: () -> Unit) {
    val error = MaterialTheme.colorScheme.error
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { DeleteIcon() },
        modifier = modifier,
        colors = MenuDefaults.itemColors(textColor = error, leadingIconColor = error),
        onClick = onClick,
    )
}

@Composable
internal fun DeleteIcon(description: String? = null) {
    QingjiIcon(ActionIcon.Delete, description)
}
