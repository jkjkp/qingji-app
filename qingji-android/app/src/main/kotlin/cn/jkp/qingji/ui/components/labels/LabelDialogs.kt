package cn.jkp.qingji.ui.components.labels

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.theme.DialogTitleWeight
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

/** 新建与改名共用的名称对话框：打开即聚焦输入，确认在弹窗内完成，不占页面版面。 */
@Composable
internal fun LabelNameDialog(
    title: String,
    fieldLabel: String,
    value: String,
    onValueChange: (String) -> Unit,
    confirmLabel: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = DialogTitleWeight) },
        text = {
            OutlinedTextField(
                modifier = Modifier.dismissKeyboardOutside().focusRequester(focus).testTag("labelNameInput"),
                value = value, onValueChange = onValueChange,
                label = { Text(fieldLabel) },
                singleLine = true,
                enabled = !busy,
            )
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.keyboardTap().testTag("labelNameConfirm"),
                onClick = onSave,
                enabled = !busy && value.isNotBlank(),
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消", fontWeight = SecondaryActionWeight) } },
    )
}

@Composable
internal fun LabelMergeDialog(
    title: String,
    message: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = DialogTitleWeight) },
        text = { Text(message, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = { TextButton(onClick = onConfirm, enabled = !busy) { Text("合并") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消", fontWeight = SecondaryActionWeight) } },
    )
}

@Composable
internal fun LabelPurgeDialog(
    title: String,
    message: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = DialogTitleWeight) },
        text = { Text(message, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !busy,
                modifier = Modifier.testTag("purgeConfirm"),
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) { Text("彻底清除") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消", fontWeight = SecondaryActionWeight) } },
    )
}
