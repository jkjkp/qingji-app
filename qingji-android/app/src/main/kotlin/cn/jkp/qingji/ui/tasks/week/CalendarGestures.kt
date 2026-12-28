package cn.jkp.qingji.ui.tasks.week

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import cn.jkp.qingji.domain.task.CalendarDraft
import cn.jkp.qingji.domain.task.DragPart
import cn.jkp.qingji.domain.task.WeekEntry
import cn.jkp.qingji.domain.task.dragPart
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

internal typealias OpenSchedule = (Long?, CalendarDraft?) -> Unit
internal data class DragPreview(
    val draft: CalendarDraft,
    val part: DragPart,
    val shift: Int,
    val minutes: Float,
    val entry: WeekEntry,
) {
    val label: String get() {
        if (entry.repeating) return "松开编辑整组重复待办"
        val action = when (part) {
            DragPart.START -> "调整开始"
            DragPart.END -> "调整截止"
            DragPart.MOVE -> "移动"
        }
        val format = DateTimeFormatter.ofPattern("M/d HH:mm")
        return action + " · " + listOfNotNull(draft.start, draft.due).joinToString(" – ") { it.format(format) }
    }
}

internal fun Modifier.createOnHold(day: LocalDate, open: OpenSchedule) = pointerInput(day) {
    detectTapGestures(onLongPress = { position ->
        val minute = (position.y / density).toInt()
        if (minute in 0..1439) open(null, CalendarDraft.create(day, minute))
    })
}

internal fun Modifier.editOnDrag(
    entry: WeekEntry, dayIndex: Int, dayCount: Int, columnWidth: Int,
    preview: (DragPreview?) -> Unit, open: OpenSchedule,
) = pointerInput(entry, dayIndex, dayCount, columnWidth) {
    var part = DragPart.MOVE
    var distance = Offset.Zero
    var current: DragPreview? = null
    fun update() {
        val shift = if (part != DragPart.MOVE) 0 else (distance.x / columnWidth.coerceAtLeast(1)).roundToInt()
            .coerceIn(-dayIndex, dayCount - 1 - dayIndex)
        val minutes = distance.y / density
        val initial = entry.interval ?: CalendarDraft(null, null)
        val draft = initial.drag(part, shift, minutes)
        current = DragPreview(draft, part, shift, minutes, entry)
        preview(current)
    }
    detectDragGesturesAfterLongPress(
        onDragStart = {
            part = entry.dragPart(it.y / size.height.coerceAtLeast(1))
            distance = Offset.Zero
            update()
        },
        onDragCancel = { preview(null) },
        onDragEnd = {
            preview(null)
            val proposed = current?.draft?.takeIf { !entry.repeating && entry.interval != null && it != entry.interval }
            open(entry.id, proposed)
        },
    ) { change, delta ->
        change.consume()
        distance += delta
        update()
    }
}
