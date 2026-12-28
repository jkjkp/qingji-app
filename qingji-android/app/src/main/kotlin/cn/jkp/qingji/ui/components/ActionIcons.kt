package cn.jkp.qingji.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.R

internal enum class ActionIcon(@get:DrawableRes val drawable: Int) {
    Add(R.drawable.ic_add),
    Minus(R.drawable.ic_minus),
    Close(R.drawable.ic_close),
    More(R.drawable.ic_more),
    Edit(R.drawable.ic_edit),
    Delete(R.drawable.ic_delete),
    Copy(R.drawable.ic_copy),
    Check(R.drawable.ic_check),
    Send(R.drawable.ic_arrow_up),
    Stop(R.drawable.ic_stop),
    Latest(R.drawable.ic_arrow_down),
    Search(R.drawable.ic_search),
    NewChat(R.drawable.ic_new_chat),
    Warning(R.drawable.ic_warning),
}

@Composable
internal fun QingjiIcon(
    icon: ActionIcon,
    description: String? = null,
    size: Dp = 24.dp,
    tint: Color = LocalContentColor.current,
) {
    Icon(painterResource(icon.drawable), description, Modifier.size(size), tint)
}

@Composable
internal fun QingjiIconButton(
    icon: ActionIcon,
    description: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = modifier.size(48.dp), enabled = enabled) {
        QingjiIcon(icon, description)
    }
}
