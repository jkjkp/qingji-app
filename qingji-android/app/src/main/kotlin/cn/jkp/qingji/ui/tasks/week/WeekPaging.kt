package cn.jkp.qingji.ui.tasks.week

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.task.TaskWeek
import cn.jkp.qingji.domain.task.WeekEntry
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch

private val pageSnap = tween<Float>(200, easing = LinearOutSlowInEasing)

/** 只保存实际日期。两处翻页各自跟手，另一处在落定时直接定位，不发起第二次动画。 */
internal class WeekNavigation(selection: MutableState<LocalDate>, val grid: Boolean) {
    var selected by selection
        private set
    private val weekday get() = selected.dayOfWeek.value - 1
    private val week get() = Mode.WEEK.pageOf(selected)
    private val contentPage get() = if (grid) week else week * 7 + weekday
    val dates = PagerState(week) { Mode.WEEK.pages }
    val content = PagerState(contentPage) { if (grid) Mode.WEEK.pages else Mode.WEEK.pages * 7 }
    var fade by mutableIntStateOf(0)
        private set

    fun dayAt(page: Int) = Mode.WEEK.first(page).plusDays(weekday.toLong())

    suspend fun step(target: Int) {
        if (dates.layoutInfo.visiblePagesInfo.isEmpty()) select(dayAt(target))
        else dates.animateScrollToPage(target, animationSpec = pageSnap)
    }

    fun select(date: LocalDate) {
        if (selected != date) fade++
        commit(date)
    }

    private fun commit(date: LocalDate) {
        selected = date
        if (dates.currentPage != week || dates.isScrollInProgress) dates.requestScrollToPage(week)
        if (content.currentPage != contentPage || content.isScrollInProgress) content.requestScrollToPage(contentPage)
    }

    suspend fun observeDates() {
        snapshotFlow { dates.settledPage }.collect { page ->
            if (page != week) select(dayAt(page))
        }
    }

    suspend fun observeContent() {
        snapshotFlow { content.settledPage }.collect { page ->
            if (page != contentPage) commit(if (grid) dayAt(page) else Mode.DAY.first(page))
        }
    }
}

private fun LocalDate.monthDay() = "${monthValue}月${dayOfMonth}日"

private fun visibleDays(selected: LocalDate, portrait: Boolean): List<LocalDate> {
    val index = selected.dayOfWeek.value - 1
    val start = selected.minusDays(index.toLong()).plusDays(if (portrait) (index - 1L).coerceIn(0, 4) else 0)
    return List(if (portrait) 3 else 7) { start.plusDays(it.toLong()) }
}

@Composable
internal fun WeekPagers(
    nav: WeekNavigation, weeks: Map<Int, TaskWeek>, today: LocalDate, zone: ZoneId, jump: Int,
    compact: Boolean, summary: @Composable () -> Unit, onGrid: ((Boolean) -> Unit)?,
    onList: (LocalDate) -> Unit, onView: (WeekEntry) -> Unit, onGroup: (List<WeekEntry>) -> Unit,
    onEdit: OpenSchedule,
) {
    LaunchedEffect(nav) {
        launch { nav.observeDates() }
        launch { nav.observeContent() }
    }
    val window = LocalWindowInfo.current.containerSize
    val portrait = window.width <= window.height
    val selected = nav.selected
    val week = weeks[Mode.WEEK.pageOf(selected)]
    if (!compact || !nav.grid) {
        HorizontalPager(nav.dates, Modifier.fillMaxWidth().testTag("weekPager"),
            flingBehavior = PagerDefaults.flingBehavior(nav.dates, snapAnimationSpec = pageSnap),
            userScrollEnabled = !nav.content.isScrollInProgress) { page ->
            val days = remember(page) { List(7) { Mode.WEEK.first(page).plusDays(it.toLong()) } }
            WeekDates(days, today, nav.dayAt(page), weeks[page], nav::select)
        }
    }
    summary()
    val title = if (nav.grid) {
        val days = visibleDays(selected, portrait)
        "周${days.first().weekday()}至周${days.last().weekday()}"
    } else {
        val label = if (selected == today) "今天" else "周${selected.weekday()}"
        val count = if (week == null) "" else " · ${week.days[selected].orEmpty().size} 项"
        "${selected.monthDay()} $label$count"
    }
    if (onGrid != null) WeekLayoutToggle(title, nav.grid, onGrid)
    else if (!nav.grid) Text(title, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.titleMedium)

    val opacity = remember(nav, nav.fade) { Animatable(if (nav.fade == 0) 1f else .35f) }
    LaunchedEffect(opacity) { if (opacity.value < 1f) opacity.animateTo(1f, tween(140)) }
    // 分开保存两种布局下各页的纵向位置，切换布局时仅重建横向手势状态。
    rememberSaveableStateHolder().SaveableStateProvider(nav.grid) {
        HorizontalPager(nav.content, Modifier.fillMaxSize().graphicsLayer { alpha = opacity.value }
            .testTag(if (nav.grid) "gridPager" else "agendaPager"),
            flingBehavior = PagerDefaults.flingBehavior(nav.content, snapAnimationSpec = pageSnap),
            userScrollEnabled = !nav.dates.isScrollInProgress) { page ->
            if (nav.grid) {
                weeks[page]?.let { data ->
                    val days = visibleDays(nav.dayAt(page), portrait)
                    Column(Modifier.fillMaxSize()) {
                        GridDates(days, today, data, onList)
                        WeekTimeGrid(days, today, zone, data.days, jump, null, onView, onGroup, onEdit)
                    }
                }
            } else {
                val date = Mode.DAY.first(page)
                weeks[page / 7]?.let { data ->
                    Box(Modifier.fillMaxSize()) {
                        AgendaList(data.days[date].orEmpty(), emptyText = "${date.monthDay()}暂无安排", onView = onView)
                    }
                }
            }
        }
    }
}
