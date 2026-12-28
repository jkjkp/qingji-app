package cn.jkp.qingji.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import cn.jkp.qingji.requireAppContainer
import cn.jkp.qingji.ui.components.SettingsDivider
import cn.jkp.qingji.ui.components.SettingsGroup
import cn.jkp.qingji.ui.components.SettingsRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.DialogTitleWeight

@Composable
internal fun BackupSetting() {
    val container = requireAppContainer()
    val resolver = container.appContext.contentResolver
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf<Uri?>(null) }
    var exporting by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun runBackup(uri: Uri, restore: Boolean) {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (restore) {
                        checkNotNull(resolver.openInputStream(uri)).use { container.backup.restore(it) }
                    } else {
                        checkNotNull(resolver.openOutputStream(uri, "wt")).use { container.backup.export(it) }
                    }
                }
                message = if (restore) "已覆盖恢复本机数据" else "已导出备份"
            } catch (_: Exception) {
                message = if (restore) "未完成恢复，请检查备份版本、内容与可用空间。"
                    else "未完成导出，请确认回合已结束且存储空间充足。"
            } finally { busy = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        it?.let { uri -> runBackup(uri, false) }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected = it }
    SettingsGroup("本机备份") {
        SettingsRow(title = "导出备份", subtitle = "保存为单个 JSON 文件", onClick = { exporting = true })
        SettingsDivider()
        SettingsRow(title = "导入备份", subtitle = "从文件覆盖恢复全部数据",
            onClick = { open.launch(arrayOf("application/json", "text/plain")) })
    }
    if (busy) AlertDialog(onDismissRequest = {}, title = { Text("正在处理备份", fontWeight = DialogTitleWeight) },
        text = { Text("请保持应用打开。") }, confirmButton = {})
    else if (exporting || selected != null) {
        fun dismiss() { selected = null; exporting = false }
        AlertDialog(onDismissRequest = ::dismiss,
            title = { Text(if (exporting) "导出明文备份？" else "覆盖本机全部数据？", fontWeight = DialogTitleWeight) },
            text = { Text(if (exporting) "文件里是全部账单、待办和想法，还包括对话历史和设置，不含 API 密钥。请妥善保存。"
                else "将用所选文件替换本机业务记录、对话历史与设置，无法撤销。只导入你信任的备份。") },
            confirmButton = {
                TextButton(onClick = {
                    if (exporting) save.launch("轻记备份.json") else selected?.let { runBackup(it, true) }
                    dismiss()
                }) { Text(if (exporting) "选择位置" else "覆盖恢复") }
            }, dismissButton = { TextButton(onClick = ::dismiss) { Text("取消", fontWeight = SecondaryActionWeight) } })
    } else if (message.isNotEmpty()) AlertDialog(onDismissRequest = { message = "" },
        text = { Text(message) }, confirmButton = { TextButton({ message = "" }) { Text("知道了", fontWeight = SecondaryActionWeight) } })
}
