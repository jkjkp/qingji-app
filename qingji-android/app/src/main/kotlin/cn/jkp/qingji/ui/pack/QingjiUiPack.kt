package cn.jkp.qingji.ui.pack

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import cn.jkp.qingji.ui.designsystem.primitives.DefaultUiComponentOverrides
import cn.jkp.qingji.ui.designsystem.primitives.UiComponentOverrides
import cn.jkp.qingji.ui.designsystem.tokens.QingjiThemeSpec

const val DEFAULT_UI_PACK_ID = "classic"
const val STANDARD_THREE_TAB_SHELL_KEY = "standard_three_tab"

@Immutable
data class UiPackMeta(
    val id: String,
    val displayName: String,
    val subtitle: String,
)

/** 稳定宿主向任意 UI 外壳注入的共享上下文与偏好控制。 */
@Stable
data class AppHostState(
    val themeMode: String,
    val onThemeModeChange: (String) -> Unit,
    val uiStyleId: String,
    val availablePacks: List<UiPackMeta>,
    val onUiStyleChange: (String) -> Unit,
    val aiEnabled: Boolean,
    val initialTaskId: Long?,
    val initialChatId: String?,
    val initialReminderHealth: Boolean,
    val topOverlayActive: Boolean = false,
    val onOpenSettings: () -> Unit = {},
    val onOpenAppearance: () -> Unit = {},
)

/**
 * 一套可插拔 UI 的最小契约：
 * - 提供主题规格与可选组件渲染器覆写；
 * - 提供顶层 RootShell 入口与外壳标识（同壳切换不重建页面树）；
 * - 可按路由键覆写特定二级页，未覆写时自动回退共享默认页面。
 */
interface QingjiUiPack {
    val meta: UiPackMeta
    val shellKey: String get() = meta.id
    fun themeSpec(darkTheme: Boolean): QingjiThemeSpec
    val componentOverrides: UiComponentOverrides get() = DefaultUiComponentOverrides

    @Composable
    fun RootShell(
        host: AppHostState,
        renderDestination: @Composable (QingjiDestination, onBack: () -> Unit) -> Unit,
    )

    @Composable
    fun renderOverride(destination: QingjiDestination, onBack: () -> Unit): Boolean = false
}

/** 旧 ID 仅用于读取偏好与备份，不出现在可选风格中。 */
class UiPackRegistry(
    packs: List<QingjiUiPack>,
    private val legacyIds: Map<String, String> = emptyMap(),
) {
    init {
        require(packs.isNotEmpty()) { "至少需要注册一套 UI 包" }
        require(packs.map { it.meta.id }.distinct().size == packs.size) { "UI 包 ID 不得重复" }
    }

    val all: List<QingjiUiPack> = packs.toList()
    val metas: List<UiPackMeta> = packs.map { it.meta }

    internal fun currentId(id: String): String = legacyIds[id] ?: id

    fun resolve(id: String?): QingjiUiPack {
        val current = id?.let(::currentId)
        return all.firstOrNull { it.meta.id == current }
            ?: all.firstOrNull { it.meta.id == DEFAULT_UI_PACK_ID }
            ?: all.first()
    }
}
