package cn.jkp.qingji.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.settings.LlmModelEntity
import cn.jkp.qingji.data.settings.ToolSupport

@Composable
internal fun ModelRow(model: LlmModelEntity, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(model.displayName ?: model.modelKey, style = MaterialTheme.typography.bodyLarge)
            LlmHint(
                if (model.displayName == null) toolSupportText(model)
                else "${model.modelKey} · ${toolSupportText(model)}",
            )
        }
        RadioButton(selected = selected, onClick = null)
    }
}

internal fun toolSupportText(model: LlmModelEntity?): String = when (model?.toolSupport) {
    ToolSupport.FULL -> "支持工具调用"
    ToolSupport.NONE -> "不支持工具调用，将退回单次归纳"
    else -> "工具调用未测试"
}
