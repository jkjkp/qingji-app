package cn.jkp.qingji.ui.mine

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import cn.jkp.qingji.R
import cn.jkp.qingji.domain.activity.heatScopeKinds
import cn.jkp.qingji.domain.activity.heatmapRange
import cn.jkp.qingji.rememberAppContainer
import cn.jkp.qingji.ui.components.QingjiTile
import cn.jkp.qingji.ui.components.QingjiTileTone
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.catch
import java.time.LocalDate

/** 只有「我的」概览是根标签页；其余页面都隐藏底栏并走顶部/系统返回。 */
internal fun mineAtRoot(page: String): Boolean = page == "我的"

@Composable
fun MineScreen(
    modifier: Modifier = Modifier,
    onOpenSearch: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenIdeas: () -> Unit = {},
    onOpenLabels: () -> Unit = {},
    onOpenDay: (LocalDate) -> Unit = {},
    appearanceSummary: String = "经典极简 · 跟随系统",
    onOpenAppearance: (() -> Unit)? = null,
    ledgerSlot: @Composable (Modifier) -> Unit = { slotModifier ->
        QingjiTile(
            title = "账单",
            lines = listOf("${LocalDate.now().monthValue} 月", ""),
            onClick = {},
            modifier = slotModifier,
            icon = R.drawable.ic_ledger,
            tone = QingjiTileTone.Peach,
        )
    },
) {
    var scope by rememberSaveable { mutableStateOf("全部") }
    val today = remember { LocalDate.now() }
    val heatRange = remember(today) { heatmapRange(today) }
    var selectedDay by rememberSaveable { mutableStateOf(today.toString()) }
    val date = LocalDate.parse(selectedDay)
    // 预览只展示占位数量与空网格，运行期由注入的仓库与容器缓存驱动。
    val inspection = LocalInspectionMode.current
    val container = rememberAppContainer()
    val cache = container?.overviewCache
    val ideaRepository = if (inspection) null else container?.ideas
    val heatStore = if (inspection) null else container?.heatScopeStore
    val activityRepository = if (inspection) null else container?.activity
    var ideaCount by remember(inspection) {
        mutableStateOf<Int?>(if (inspection) PREVIEW_IDEA_COUNT else cache?.ideaCount)
    }
    var heatCounts by remember(scope) {
        mutableStateOf(if (cache?.heatScope == scope) cache.heatCounts else emptyMap())
    }
    LaunchedEffect(heatStore) { heatStore?.scope?.catch { }?.collect { scope = it } }
    LaunchedEffect(activityRepository, scope) {
        activityRepository?.observeHeat(heatScopeKinds(scope))?.catch { }?.collect {
            if (cache != null) {
                cache.heatScope = scope
                cache.heatCounts = it
            }
            heatCounts = it
        }
    }
    LaunchedEffect(ideaRepository) {
        ideaRepository?.observeCount()?.catch { }?.collect {
            if (cache != null) cache.ideaCount = it
            ideaCount = it
        }
    }

    Column(modifier) {
        MineHead(onOpenSearch)
        MineOverview(
            heatCounts, heatRange, date, ideaCount,
            onDayChange = { selectedDay = it.toString() },
            onOpenDay = onOpenDay,
            onOpenSettings = onOpenSettings,
            onOpenIdeas = onOpenIdeas,
            onOpenLabels = onOpenLabels,
            ledgerSlot = ledgerSlot,
            modifier = Modifier.weight(1f),
            appearanceSummary = appearanceSummary,
            onOpenAppearance = onOpenAppearance,
        )
    }
}

private const val PREVIEW_IDEA_COUNT = 168

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun MineLightPreview() { QingjiTheme { MineScreen() } }

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun MineDarkPreview() { QingjiTheme(darkTheme = true) { MineScreen() } }
