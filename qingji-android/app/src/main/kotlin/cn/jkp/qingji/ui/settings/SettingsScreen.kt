package cn.jkp.qingji.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cn.jkp.qingji.requireAppContainer
import cn.jkp.qingji.ui.components.QingjiFilterChip
import cn.jkp.qingji.ui.components.SettingsDivider
import cn.jkp.qingji.ui.components.SettingsGroup
import cn.jkp.qingji.ui.components.SettingsRow
import cn.jkp.qingji.ui.pack.DEFAULT_UI_PACK_ID
import cn.jkp.qingji.ui.pack.UiPackMeta
import cn.jkp.qingji.ui.theme.QingjiSpacing
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

@Composable
internal fun SettingsScreen(
    theme: String,
    onThemeChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    onCategories: () -> Unit,
    onTags: () -> Unit,
    onHealth: () -> Unit,
    onLlmConfig: () -> Unit,
    uiStyle: String = DEFAULT_UI_PACK_ID,
    availableStyles: List<UiPackMeta> = emptyList(),
    onUiStyleChange: (String) -> Unit = {},
    onAppearance: (() -> Unit)? = null,
) {
    val container = requireAppContainer()
    val heatStore = container.heatScopeStore
    val uiScope = rememberCoroutineScope()
    // 口径直接以已持久化的值为准，设置页与「我的」概览共用同一份 DataStore 来源。
    var scope by rememberSaveable { mutableStateOf("全部") }
    LaunchedEffect(heatStore) { heatStore.scope.catch { }.collect { scope = it } }

    LazyColumn(
        modifier.fillMaxWidth().testTag("settingsList"),
        contentPadding = PaddingValues(
            start = QingjiSpacing.PageHorizontal,
            top = QingjiSpacing.GapMd,
            end = QingjiSpacing.PageHorizontal,
            bottom = QingjiSpacing.ListBottom,
        ),
        verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapLg),
    ) {
        item {
            SettingsGroup("AI 与对话") {
                LlmSettingsEntryRow(onLlmConfig)
                SettingsDivider()
                ExecutionSetting()
                SettingsDivider()
                HistorySetting()
            }
        }
        item {
            SettingsGroup("记录与提醒") {
                DefaultTimeSetting(onHealth)
                SettingsDivider()
                SettingsRow(
                    title = "记账类别管理",
                    subtitle = "增删类别，历史账目保留",
                    showChevron = true,
                    onClick = onCategories,
                )
                SettingsDivider()
                SettingsRow(
                    title = "想法标签管理",
                    subtitle = "增删标签，历史想法保留",
                    showChevron = true,
                    onClick = onTags,
                )
            }
        }
        item { BackupSetting() }
        item {
            SettingsGroup("外观与统计") {
                if (onAppearance != null) {
                    val activeStyleName = availableStyles.firstOrNull { it.id == uiStyle }?.displayName ?: "经典极简"
                    SettingsRow(
                        title = "主题与风格预览",
                        subtitle = "可视化切换界面风格与明暗模式",
                        trailingText = "$activeStyleName · $theme",
                        showChevron = true,
                        onClick = onAppearance,
                    )
                    SettingsDivider()
                }
                Column(
                    modifier = Modifier.padding(QingjiSpacing.CardPadding),
                    verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                ) {
                    Text("主题", style = MaterialTheme.typography.bodyLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                        verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                    ) {
                        listOf("跟随系统", "浅色", "深色").forEach {
                            QingjiFilterChip(it, theme == it, { onThemeChange(it) })
                        }
                    }
                }
                if (availableStyles.size > 1) {
                    SettingsDivider()
                    Column(
                        modifier = Modifier.padding(QingjiSpacing.CardPadding),
                        verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                    ) {
                        Text("界面风格", style = MaterialTheme.typography.bodyLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                            verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                        ) {
                            availableStyles.forEach { pack ->
                                QingjiFilterChip(
                                    text = pack.displayName,
                                    selected = uiStyle == pack.id,
                                    onClick = { onUiStyleChange(pack.id) },
                                )
                            }
                        }
                        availableStyles.firstOrNull { it.id == uiStyle }?.subtitle?.let { desc ->
                            Text(
                                desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                SettingsDivider()
                Column(
                    modifier = Modifier.padding(QingjiSpacing.CardPadding),
                    verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                ) {
                    Text("热力图统计口径", style = MaterialTheme.typography.bodyLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                        verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                    ) {
                        listOf("全部", "待办", "账目", "想法").forEach {
                            QingjiFilterChip(it, scope == it, {
                                scope = it
                                uiScope.launch { heatStore.set(it) }
                            })
                        }
                    }
                    Text(
                        "按所选类型展示热力图。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
