package cn.jkp.qingji.ui.mine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cn.jkp.qingji.R
import cn.jkp.qingji.domain.activity.HeatmapRange
import cn.jkp.qingji.ui.components.QingjiSectionHead
import cn.jkp.qingji.ui.components.QingjiTile
import cn.jkp.qingji.ui.components.QingjiTileTone
import cn.jkp.qingji.ui.theme.QingjiSpacing
import java.time.LocalDate

@Composable
internal fun MineOverview(
    counts: Map<LocalDate, Int>, range: HeatmapRange, date: LocalDate, ideaCount: Int?,
    onDayChange: (LocalDate) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenIdeas: () -> Unit,
    ledgerSlot: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    appearanceSummary: String = "经典极简 · 跟随系统",
    onOpenAppearance: (() -> Unit)? = null,
) {
    LazyColumn(
        modifier.fillMaxWidth().testTag("mineOverview"),
        contentPadding = PaddingValues(
            start = QingjiSpacing.PageHorizontal,
            top = QingjiSpacing.GapSm,
            end = QingjiSpacing.PageHorizontal,
            bottom = QingjiSpacing.ListBottom,
        ),
        verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapMd),
    ) {
        item { ActivityHeatmapCard(counts, range, date, onDayChange, onOpenDay) }
        item {
            // Two square tiles as in the prototype; a wrapping row would stop them reading as a pair.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapMd)) {
                ledgerSlot(Modifier.weight(1f).aspectRatio(1f))
                QingjiTile(
                    title = "想法",
                    lines = listOf("最近 12 个月", ideaCount?.let { "$it 条记录" } ?: ""),
                    onClick = onOpenIdeas,
                    modifier = Modifier.weight(1f).aspectRatio(1f),
                    icon = R.drawable.ic_idea,
                    tone = QingjiTileTone.Lavender,
                )
            }
        }
        item {
            // 分节区之间使用 GapLg（20dp，扣除列表项间 12dp 后补 8dp）建立清晰分组层次。
            Column(
                Modifier.padding(top = QingjiSpacing.GapLg - QingjiSpacing.GapMd),
                verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
            ) {
                QingjiSectionHead("其他")
                if (onOpenAppearance != null) {
                    MineEntryRow("主题与风格", appearanceSummary, onClick = onOpenAppearance)
                }
                MineEntryRow("设置", "AI、提醒、类别与备份", onClick = onOpenSettings)
            }
        }
        item {
            Box(Modifier.padding(top = QingjiSpacing.GapSm)) {
                MutedText("一笔一记，慢慢积累。")
            }
        }
    }
}
