package cn.jkp.qingji.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.settings.CurrentSelection
import cn.jkp.qingji.data.settings.LlmKeyStore
import cn.jkp.qingji.data.settings.LlmRepository
import cn.jkp.qingji.data.settings.LlmTestResult
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.components.SettingsRow
import cn.jkp.qingji.data.settings.ProviderStatus
import cn.jkp.qingji.ui.components.QingjiSectionHead
import cn.jkp.qingji.ui.components.QingjiSurface
import kotlinx.coroutines.launch
import cn.jkp.qingji.rememberAppContainer

/** 设置页、列表页与详情页共用同一个数据入口；预览模式不碰数据库与 DataStore。 */
@Composable
internal fun rememberLlmRepository(): LlmRepository? {
    val inspection = LocalInspectionMode.current
    val container = rememberAppContainer()
    return remember(inspection, container) {
        if (inspection) null else container?.llm
    }
}

/** A 设置页入口：副标题为「厂商 · 当前模型」，未配置时为「未配置」。 */
@Composable
internal fun LlmSettingsEntryRow(onOpen: () -> Unit) {
    val repo = rememberLlmRepository()
    var current by remember { mutableStateOf<CurrentSelection?>(null) }
    var configured by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(repo) {
        val active = repo ?: return@LaunchedEffect
        active.ensureReady()
        launch { active.observeCurrent().collect { current = it } }
        launch { active.configuredProviders.collect { configured = it } }
    }
    SettingsRow(
        title = "AI 模型",
        subtitle = llmEntrySubtitle(current, configured),
        showChevron = true,
        onClick = onOpen,
    )
}

/** B 模型服务：厂商卡片，显示模型数量与状态（未配置密钥 / 已连接 / 连接失败）。 */
@Composable
internal fun LlmProviderListScreen(onOpenProvider: (Long, String) -> Unit, modifier: Modifier = Modifier) {
    val repo = rememberLlmRepository()
    var providers by remember { mutableStateOf<List<ProviderStatus>>(emptyList()) }
    LaunchedEffect(repo) {
        val active = repo ?: return@LaunchedEffect
        active.ensureReady()
        active.observeProviders().collect { providers = it }
    }
    LazyColumn(
        modifier.fillMaxWidth().testTag("llmProviders"),
        contentPadding = PaddingValues(start = 20.dp, top = 4.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { QingjiSectionHead("模型服务") }
        items(providers, key = { it.provider.id }) { status ->
            ProviderRow(status) { onOpenProvider(status.provider.id, status.provider.displayName) }
        }
        item { LlmHint("按厂商管理地址与密钥，模型只填模型 ID。密钥只存本机，不进入导出。") }
    }
}

@Composable
private fun ProviderRow(status: ProviderStatus, onClick: () -> Unit) {
    QingjiSurface(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(status.provider.displayName, style = MaterialTheme.typography.bodyLarge)
                LlmHint("${status.modelCount} 个模型 · ${providerStatusText(status)}")
            }
            QingjiChevron(Modifier.size(14.dp))
        }
    }
}

internal fun providerStatusText(status: ProviderStatus): String = when {
    !status.hasKey -> "未配置密钥"
    status.provider.lastTestResult == LlmTestResult.OK -> "已连接"
    status.provider.lastTestResult == LlmTestResult.FAILED -> "连接失败"
    else -> "未测试"
}

private fun llmEntrySubtitle(current: CurrentSelection?, configured: Set<String>): String {
    val selection = current ?: return "未配置"
    val provider = selection.provider
    if (provider.providerKey !in configured) return "${provider.displayName} · 未配置密钥"
    return "${provider.displayName} · ${selection.model.displayName ?: selection.model.modelKey}"
}

@Composable
internal fun LlmHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
