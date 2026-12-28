package cn.jkp.qingji.ui.settings

import cn.jkp.qingji.data.settings.*
import androidx.compose.material3.Switch
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.edit
import cn.jkp.qingji.requireAppContainer
import cn.jkp.qingji.ui.components.SettingsDivider
import cn.jkp.qingji.ui.components.SettingsRow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
internal fun ExecutionSetting() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val container = requireAppContainer()
    val enabled by remember { ctx.aiEnabled }.collectAsState(true)
    SettingsRow(
        title = "AI 辅助",
        trailing = {
            Switch(
                checked = enabled,
                onCheckedChange = { on ->
                    scope.launch {
                        ctx.agentSettings.edit { it[aiKey] = on }
                        if (!on) container.turnCoordinator.stop()
                    }
                },
            )
        },
    )
    if (!enabled) return
    val confirm by remember { ctx.agentSettings.data.map { it[confirmKey] ?: true } }.collectAsState(true)
    SettingsDivider()
    SettingsRow(
        title = "新增记录总是确认",
        subtitle = "关闭后可自动保存明确的单条新增。修改、删除和批量操作仍需确认。",
        trailing = {
            Switch(
                checked = confirm,
                onCheckedChange = { scope.launch { ctx.agentSettings.edit { data -> data[confirmKey] = it } } },
            )
        },
    )
}
