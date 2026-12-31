package cn.jkp.qingji.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

/** 「测试连接」的原理解释：收进按需打开的说明弹窗，不在设置页常驻两行小字。 */
@Composable
internal fun LlmTestHelp() {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton({ open = true }, Modifier.heightIn(min = 48.dp)) {
        Text("测试说明", fontWeight = SecondaryActionWeight, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("测试连接会做什么") },
            text = {
                Text(
                    "会发两次最小请求：一次普通对话验证地址与密钥，一次带假工具验证该模型是否支持工具调用。" +
                        "连接成功不代表图片输入、长上下文等能力都可用。",
                    Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = { TextButton({ open = false }) { Text("知道了", fontWeight = SecondaryActionWeight) } },
        )
    }
}
