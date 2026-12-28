package cn.jkp.qingji

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.ideas.IdeaScreen
import cn.jkp.qingji.ui.ideas.IdeaTagScreen
import cn.jkp.qingji.ui.ledger.LedgerEntryCard
import cn.jkp.qingji.ui.ledger.LedgerScreen
import cn.jkp.qingji.ui.mine.DayActivityScreen
import cn.jkp.qingji.ui.mine.MineScreen
import cn.jkp.qingji.ui.navigation.MineRoute
import cn.jkp.qingji.ui.navigation.parentMineRoute
import cn.jkp.qingji.ui.pack.DEFAULT_UI_PACK_ID
import cn.jkp.qingji.ui.pack.UiPackMeta
import cn.jkp.qingji.ui.settings.AppearanceScreen
import cn.jkp.qingji.ui.settings.LlmProviderDetailScreen
import cn.jkp.qingji.ui.settings.LlmProviderListScreen
import cn.jkp.qingji.ui.settings.SettingsScreen
import cn.jkp.qingji.ui.settings.ReminderHealthScreen
import cn.jkp.qingji.ui.settings.ManufacturerGuideScreen
import java.time.LocalDate

private const val ROOT = "root"
private const val HEALTH = "reminder-health"
private const val GUIDE = "reminder-guide"
private const val SETTINGS = "settings"
private const val APPEARANCE = "appearance"
private const val LEDGER = "ledger"
private const val LEDGER_CATEGORIES = "ledger-categories"
private const val IDEAS = "ideas"
private const val IDEA_TAGS = "idea-tags"
private const val LLM_PROVIDERS = "llm-providers"
private const val LLM_PROVIDER_DETAIL = "llm-provider-detail"
private const val DAY_ACTIVITY = "day-activity"

private val MineRouteSaver = Saver<MineRoute, Any>(
    save = { route ->
        when (route) {
            MineRoute.Root -> ROOT
            MineRoute.ReminderHealth -> HEALTH
            MineRoute.ReminderGuide -> GUIDE
            MineRoute.Settings -> SETTINGS
            is MineRoute.Appearance -> arrayListOf<Any>(APPEARANCE, route.fromSettings)
            MineRoute.Ledger -> LEDGER
            MineRoute.LedgerCategories -> LEDGER_CATEGORIES
            MineRoute.Ideas -> IDEAS
            MineRoute.IdeaTags -> IDEA_TAGS
            MineRoute.LlmProviders -> LLM_PROVIDERS
            is MineRoute.LlmProviderDetail -> arrayListOf<Any>(LLM_PROVIDER_DETAIL, route.id, route.name)
            is MineRoute.DayActivity -> arrayListOf<Any>(DAY_ACTIVITY, route.day)
        }
    },
    restore = { saved ->
        when (saved) {
            HEALTH -> MineRoute.ReminderHealth
            GUIDE -> MineRoute.ReminderGuide
            SETTINGS -> MineRoute.Settings
            LEDGER -> MineRoute.Ledger
            LEDGER_CATEGORIES -> MineRoute.LedgerCategories
            IDEAS -> MineRoute.Ideas
            IDEA_TAGS -> MineRoute.IdeaTags
            LLM_PROVIDERS -> MineRoute.LlmProviders
            is List<*> -> when (saved.getOrNull(0)) {
                APPEARANCE -> MineRoute.Appearance(saved.getOrNull(1) as? Boolean ?: false)
                DAY_ACTIVITY -> MineRoute.DayActivity(saved.getOrNull(1) as? String ?: "")
                else -> MineRoute.LlmProviderDetail(
                    (saved.getOrNull(1) as? Number)?.toLong() ?: 0L,
                    saved.getOrNull(2) as? String ?: "",
                )
            }
            else -> MineRoute.Root
        }
    },
)

/**
 * 「我的」标签页宿主：承接概览、设置与各子页的类型安全路由，
 * 子页统一由顶层装配，ui.mine / ui.settings / ui.search 等互不导入。
 */
@Composable
fun MineHost(
    theme: String,
    onThemeChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    initialHealth: Boolean = false,
    searchOpen: Boolean = false,
    onAtRootChange: (Boolean) -> Unit = {},
    onOpenSearch: (SearchKind?) -> Unit = {},
    initialRoute: MineRoute = if (initialHealth) MineRoute.ReminderHealth else MineRoute.Root,
    onExitRoot: (() -> Unit)? = null,
    uiStyle: String = DEFAULT_UI_PACK_ID,
    availableStyles: List<UiPackMeta> = emptyList(),
    onUiStyleChange: (String) -> Unit = {},
    onOpenSettings: (() -> Unit)? = null,
    onOpenAppearance: (() -> Unit)? = null,
) {
    var route by rememberSaveable(initialRoute, stateSaver = MineRouteSaver) { mutableStateOf(initialRoute) }
    val currentOnAtRootChange by rememberUpdatedState(onAtRootChange)
    LaunchedEffect(route) { currentOnAtRootChange(route == MineRoute.Root) }
    fun navigateBack(from: MineRoute) {
        val parent = parentMineRoute(from)
        if (onExitRoot != null && (from == initialRoute || parent == MineRoute.Root)) {
            onExitRoot()
        } else {
            route = parent
        }
    }
    BackHandler(enabled = !searchOpen && (route != MineRoute.Root || onExitRoot != null)) {
        if (route == MineRoute.Root) onExitRoot?.invoke() else navigateBack(route)
    }

    Column(modifier) {
        val current = route
        when (current) {
            MineRoute.Root -> {
                val styleName = availableStyles.firstOrNull { it.id == uiStyle }?.displayName ?: "经典极简"
                MineScreen(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    onOpenSearch = { onOpenSearch(null) },
                    onOpenSettings = { onOpenSettings?.invoke() ?: run { route = MineRoute.Settings } },
                    onOpenIdeas = { route = MineRoute.Ideas },
                    onOpenDay = { route = MineRoute.DayActivity(it.toString()) },
                    appearanceSummary = "$styleName · $theme",
                    onOpenAppearance = { onOpenAppearance?.invoke() ?: run { route = MineRoute.Appearance(fromSettings = false) } },
                    ledgerSlot = { slotModifier ->
                        LedgerEntryCard(onClick = { route = MineRoute.Ledger }, modifier = slotModifier)
                    },
                )
            }

            MineRoute.Ledger -> LedgerScreen(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onClose = { navigateBack(current) },
            )

            MineRoute.Ideas -> IdeaScreen(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onClose = { navigateBack(current) },
                onOpenSearch = { onOpenSearch(SearchKind.IDEA) },
            )

            MineRoute.IdeaTags -> IdeaTagScreen(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onClose = { navigateBack(current) },
            )

            is MineRoute.DayActivity -> DayActivityScreen(
                day = LocalDate.parse(current.day),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onDayChange = { route = MineRoute.DayActivity(it.toString()) },
                onClose = { navigateBack(current) },
                detail = { target, close -> RecordDetailHost(target, onClose = close, manual = true) },
            )

            MineRoute.ReminderHealth, MineRoute.ReminderGuide,
            MineRoute.Settings, is MineRoute.Appearance, MineRoute.LlmProviders, MineRoute.LedgerCategories,
            is MineRoute.LlmProviderDetail -> {
                val title = when (current) {
                    MineRoute.ReminderHealth -> "提醒保障"
                    MineRoute.ReminderGuide -> "手机设置教程"
                    MineRoute.Settings -> "设置"
                    is MineRoute.Appearance -> "主题与风格"
                    MineRoute.LlmProviders -> "AI 模型"
                    MineRoute.LedgerCategories -> "记账类别管理"
                    is MineRoute.LlmProviderDetail -> current.name.ifBlank { "厂商详情" }
                }
                if (current != MineRoute.LedgerCategories) QingjiTopBar(
                    title = title,
                    navigation = { QingjiBackButton { navigateBack(current) } },
                )
                when (current) {
                    MineRoute.ReminderHealth -> ReminderHealthScreen { route = MineRoute.ReminderGuide }
                    MineRoute.ReminderGuide -> ManufacturerGuideScreen()
                    MineRoute.Settings -> SettingsScreen(
                        onHealth = { route = MineRoute.ReminderHealth },
                        theme = theme,
                        onThemeChange = onThemeChange,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        onCategories = { route = MineRoute.LedgerCategories },
                        onTags = { route = MineRoute.IdeaTags },
                        onLlmConfig = { route = MineRoute.LlmProviders },
                        uiStyle = uiStyle,
                        availableStyles = availableStyles,
                        onUiStyleChange = onUiStyleChange,
                        onAppearance = { onOpenAppearance?.invoke() ?: run { route = MineRoute.Appearance(fromSettings = true) } },
                    )
                    is MineRoute.Appearance -> AppearanceScreen(
                        theme = theme,
                        onThemeChange = onThemeChange,
                        uiStyle = uiStyle,
                        availableStyles = availableStyles,
                        onUiStyleChange = onUiStyleChange,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    MineRoute.LlmProviders -> LlmProviderListScreen(
                        onOpenProvider = { id, name -> route = MineRoute.LlmProviderDetail(id, name) },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    is MineRoute.LlmProviderDetail -> LlmProviderDetailScreen(
                        providerId = current.id,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    MineRoute.LedgerCategories -> LedgerScreen(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        categoryMode = true,
                        onClose = { navigateBack(current) },
                    )
                }
            }
        }
    }
}
