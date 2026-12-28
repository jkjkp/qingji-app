package cn.jkp.qingji.ui.tasks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

@Stable
class TasksUiState {
    var picker by mutableStateOf<Pair<TaskSample, Boolean>?>(null)
    internal var notice by mutableStateOf<PostponeNotice?>(null)
    internal var postponeVersion = 0L
    var reveal by mutableStateOf<Long?>(null)
    var highlight by mutableStateOf<Long?>(null)
    var detailId by mutableStateOf<Long?>(null)

    /** 左侧抽屉的日 / 周 / 月 / 年探索视图，需求外功能，待确认探索。 */
    var view by mutableStateOf("日")

    /** 用户手动切换过折叠态的分节集合；实际折叠状态由默认规则与该集合异或决定。 */
    var toggledSections by mutableStateOf(emptySet<String>())
}

/**
 * 「进行中」页展示策略：
 * - 非搜索且非全空时，保留「今天 / 明天」纯展示空占位。
 * - 有近期待办（常规 / 今天 / 明天 / 本周）且非搜索时，「下周 / 更晚」默认收起，近期全空或搜索时默认展开。「未安排」始终默认展开。
 */
internal data class DoingListLayout(
    val showEmptyDayPlaceholders: Boolean,
    val laterCollapsedByDefault: Boolean,
    val showAllClearEmpty: Boolean,
) {
    fun collapsedByDefault(section: String): Boolean =
        laterCollapsedByDefault && (section == "下周" || section == "更晚")
}

internal fun doingListLayout(
    hasMainRows: Boolean,
    hasLaterRows: Boolean,
    searching: Boolean,
): DoingListLayout {
    val showAllClearEmpty = !hasMainRows && !hasLaterRows
    return DoingListLayout(
        showEmptyDayPlaceholders = !searching && !showAllClearEmpty,
        laterCollapsedByDefault = hasMainRows && !searching,
        showAllClearEmpty = showAllClearEmpty,
    )
}

internal fun isSectionCollapsed(section: String, defaultCollapsed: Boolean, toggled: Set<String>): Boolean =
    if (section in toggled) !defaultCollapsed else defaultCollapsed

internal data class PostponeOption(val label: String, val date: LocalDate, val dateHint: String)

/**
 * 逾期单项推迟的快捷日期选项：今天 / 明天 / 后天 / 下周一，日期去重。
 */
internal fun postponeQuickOptions(today: LocalDate): List<PostponeOption> {
    val tomorrow = today.plusDays(1)
    val nextMonday = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
    val after = today.plusDays(2)
    val third = if (nextMonday <= after) "一周后" to today.plusWeeks(1) else "下周一" to nextMonday
    fun hint(date: LocalDate) = "${date.monthValue}/${date.dayOfMonth}"
    return listOf(
        PostponeOption("今天", today, hint(today)),
        PostponeOption("明天", tomorrow, hint(tomorrow)),
        PostponeOption("后天", after, hint(after)),
        PostponeOption(third.first, third.second, hint(third.second)),
    )
}

/** 推迟确认后的提示文案标签。 */
internal fun postponeFeedbackLabel(today: LocalDate, targetDate: LocalDate, targetTime: String?): String {
    val dayText = when (targetDate) {
        today -> "今天"
        today.plusDays(1) -> "明天"
        today.plusDays(2) -> "后天"
        else -> "${targetDate.monthValue}月${targetDate.dayOfMonth}日"
    }
    val timeText = targetTime?.trim()?.ifEmpty { null }
    return if (timeText != null) "$dayText $timeText" else dayText
}

private val tasksUiStateSaver = mapSaver(
    save = { mapOf("detailId" to it.detailId, "view" to it.view, "toggledSections" to it.toggledSections.toList()) },
    restore = { saved -> TasksUiState().apply {
        detailId = saved["detailId"] as Long?
        view = saved["view"] as String
        toggledSections = (saved["toggledSections"] as? List<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
    } },
)

@Composable
fun rememberTasksUiState(): TasksUiState = rememberSaveable(saver = tasksUiStateSaver) { TasksUiState() }
