package cn.jkp.qingji.ui.settings

import cn.jkp.qingji.ui.components.keyboardTap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.text.input.TextFieldState
import cn.jkp.qingji.ui.components.QingjiPasswordField
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.agent.transport.ChatCompletionsProbe
import cn.jkp.qingji.agent.transport.LlmEndpoint
import cn.jkp.qingji.agent.transport.ProbeOutcome
import cn.jkp.qingji.agent.transport.ToolProbe
import cn.jkp.qingji.data.settings.LlmPresets
import cn.jkp.qingji.data.settings.LlmRepository
import cn.jkp.qingji.data.settings.LlmProviderEntity
import cn.jkp.qingji.data.settings.LlmTestResult
import cn.jkp.qingji.data.settings.ProviderDetail
import cn.jkp.qingji.data.settings.ToolSupport
import cn.jkp.qingji.ui.components.QingjiButton
import cn.jkp.qingji.ui.components.QingjiSectionHead
import cn.jkp.qingji.ui.components.QingjiSurface
import cn.jkp.qingji.ui.components.QingjiTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.DialogTitleWeight

/**
 * C 厂商详情，四段：服务商（只读）/ 凭据 / 模型（点击设为当前）/ 连接（两级测试）。
 * 密钥只在测试或保存前解密，界面不显示明文；失败保留输入（需求第 295 行）。
 */
@Composable
internal fun LlmProviderDetailScreen(
    providerId: Long,
    modifier: Modifier = Modifier,
    repo: LlmRepository? = rememberLlmRepository(),
    probe: ChatCompletionsProbe = remember { ChatCompletionsProbe() },
) {
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<ProviderDetail?>(null) }
    var currentId by remember { mutableStateOf<Long?>(null) }
    var keyDialog by remember { mutableStateOf(false) }
    var savingKey by remember { mutableStateOf(false) }
    var modelInput by rememberSaveable { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    LaunchedEffect(repo, providerId) {
        val active = repo ?: return@LaunchedEffect
        active.ensureReady()
        launch { active.observeProviderDetail(providerId).collect { detail = it } }
        launch { active.observeCurrent().collect { currentId = it?.model?.id } }
    }

    val provider = detail?.provider
    val models = detail?.models.orEmpty()
    // 本次工具探测的对象：当前模型；当前模型不在该厂商时退回该厂商第一个模型。
    val target = models.firstOrNull { it.id == currentId } ?: models.firstOrNull()

    val onTest: () -> Unit = {
        val active = repo
        val owner = provider
        val model = target
        if (active != null && owner != null && model != null && !testing) {
            scope.launch {
                testing = true
                notice = null
                try {
                    val key = active.apiKey(owner.providerKey).orEmpty()
                    if (key.isBlank()) {
                        notice = "请先在凭据里设置 API 密钥。"
                        return@launch
                    }
                    val endpoint = LlmEndpoint(
                        model = model.modelKey, baseUrl = owner.baseUrl,
                        disableThinking = LlmPresets.byKey(owner.providerKey)?.disableThinking == true,
                    )
                    // 第一级：厂商连通。失败时不再发第二次，避免把网络问题误写成模型不支持工具。
                    val connectivity = withContext(Dispatchers.IO) { probe.connect(endpoint, key) }
                    if (connectivity is ProbeOutcome.Failed) {
                        active.recordConnectivity(owner.id, connectivity.message)
                        notice = "测试失败：${connectivity.message}"
                        return@launch
                    }
                    active.recordConnectivity(owner.id, null)
                    when (val tools = withContext(Dispatchers.IO) { probe.probeTools(endpoint, key) }) {
                        ToolProbe.Supported -> {
                            active.recordToolSupport(model.id, ToolSupport.FULL)
                            notice = "已连接：${model.modelKey} 支持工具调用。"
                        }
                        ToolProbe.Unsupported -> {
                            active.recordToolSupport(model.id, ToolSupport.NONE)
                            notice = "已连接：${model.modelKey} 未发起工具调用，将退回单次归纳。"
                        }
                        is ToolProbe.Failed -> {
                            active.recordToolSupport(model.id, ToolSupport.UNKNOWN)
                            notice = "厂商连通正常；工具调用测试失败：${tools.message}"
                        }
                    }
                } catch (e: Exception) {
                    // 任何异常都要落回可操作状态，不能停在「测试中」。
                    notice = "测试失败：${e.message ?: "未知错误"}"
                } finally {
                    testing = false
                }
            }
        }
    }

    LazyColumn(
        modifier.fillMaxWidth().testTag("llmProviderDetail"),
        contentPadding = PaddingValues(start = 20.dp, top = 4.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { QingjiSectionHead("服务商") }
        item {
            QingjiSurface(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(provider?.displayName ?: "—", style = MaterialTheme.typography.bodyLarge)
                    LlmHint(provider?.baseUrl.orEmpty())
                    LlmHint(
                        buildString {
                            append("协议 ")
                            append(provider?.apiProtocol.orEmpty())
                            if (provider?.isBuiltin == true) append(" · 内置预设，不可编辑地址")
                        },
                    )
                }
            }
        }

        item { QingjiSectionHead("凭据") }
        item {
            QingjiSurface(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("API 密钥", style = MaterialTheme.typography.bodyLarge)
                            LlmHint(if (detail?.hasKey == true) "已保存" else "未设置")
                        }
                        TextButton(
                            onClick = { keyDialog = true },
                            enabled = provider != null,
                            modifier = Modifier.testTag("llmKeyAction"),
                        ) { Text(if (detail?.hasKey == true) "更换密钥" else "设置密钥") }
                    }
                    LlmHint("在厂商开放平台创建密钥。密钥由系统密钥库加密，只存本机，不进入导出。")
                }
            }
        }

        item { QingjiSectionHead("模型") }
        item {
            QingjiSurface(Modifier.fillMaxWidth()) {
                Column {
                    if (models.isEmpty()) {
                        Column(Modifier.padding(14.dp)) { LlmHint("还没有模型，先在下面添加一个模型 ID。") }
                    }
                    models.forEachIndexed { index, model ->
                        ModelRow(model, selected = model.id == currentId) {
                            scope.launch { repo?.selectModel(model.id) }
                        }
                        if (index != models.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        QingjiTextField(
                            value = modelInput, onValueChange = { modelInput = it },
                            label = "模型 ID", modifier = Modifier.fillMaxWidth().testTag("llmModelId"),
                        )
                        QingjiButton(
                            text = "添加模型",
                            onClick = {
                                val typed = modelInput.trim()
                                scope.launch {
                                    val added = repo?.addModel(providerId, typed) ?: false
                                    notice = if (added) "已添加模型 $typed。" else "该模型 ID 已存在。"
                                    if (added) modelInput = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = modelInput.isNotBlank(),
                        )
                    }
                }
            }
        }

        item { QingjiSectionHead("连接") }
        item {
            QingjiSurface(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("厂商连通：${connectivityText(provider)}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "模型工具调用${target?.let { "（${it.modelKey}）" }.orEmpty()}：${toolSupportText(target)}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    provider?.lastTestTime?.let {
                        LlmHint("上次测试 ${TIME_FORMAT.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))}")
                    }
                    QingjiButton(
                        text = if (testing) "测试中…" else "测试连接",
                        onClick = onTest,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !testing && provider != null,
                    )
                    notice?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    LlmHint("测试会发两次最小请求：一次普通对话验证地址与密钥，一次带假工具验证该模型是否支持工具调用。连接成功不代表图片输入、长上下文等能力都可用。")
                }
            }
        }
    }

    if (keyDialog) {
        // 密钥草稿只属于当前弹窗，不写入 SavedState。
        val keyDraft = remember { TextFieldState() }
        var keyError by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(keyDraft.text) { keyError = null }
        val owner = provider
        AlertDialog(
            onDismissRequest = { if (!savingKey) keyDialog = false },
            title = { Text(if (detail?.hasKey == true) "更换 API 密钥" else "设置 API 密钥", fontWeight = DialogTitleWeight) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    QingjiPasswordField(
                        state = keyDraft,
                        label = "API 密钥",
                        modifier = Modifier.fillMaxWidth().testTag("llmApiKeyInput"),
                        enabled = !savingKey,
                        isError = keyError != null,
                    )
                    keyError?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.keyboardTap(),
                    onClick = {
                        val active = repo ?: return@TextButton
                        val target = owner ?: return@TextButton
                        val typed = keyDraft.text.toString().trim()
                        scope.launch {
                            savingKey = true
                            try {
                                active.saveKey(target.providerKey, typed)
                                keyDialog = false
                            } catch (e: Exception) {
                                keyError = "保存失败：${e.message ?: "未知错误"}"
                            } finally {
                                savingKey = false
                            }
                        }
                    },
                    enabled = !savingKey && keyDraft.text.isNotBlank(),
                ) { Text("保存密钥") }
            },
            dismissButton = {
                TextButton(onClick = { keyDialog = false }, enabled = !savingKey) { Text("取消", fontWeight = SecondaryActionWeight) }
            },
        )
    }
}

private fun connectivityText(provider: LlmProviderEntity?): String = when (provider?.lastTestResult) {
    LlmTestResult.OK -> "已连接"
    LlmTestResult.FAILED -> "连接失败（${provider.lastTestError?.ifBlank { "原因未知" }}）"
    else -> "未测试"
}


private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")
