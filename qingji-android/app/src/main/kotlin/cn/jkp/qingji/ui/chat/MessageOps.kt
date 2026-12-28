package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIconButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import android.content.ClipData
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** 底部空间变化后仍算“在最新”的容差，对齐 DeepSeek 的 300px（约 100dp）。 */
internal val NearLatestTolerance = 100.dp

/** 距最新位置超过此距离才显示“回到最新”，与 DeepSeek 的 48dp 阈值一致。 */
internal val BackToLatestThreshold = 48.dp

/** 列表底部内容内边距中除输入胶囊外的固定留白，与 MessageViewport 的 contentPadding 共用。 */
internal val ViewportBottomPadding = 24.dp

/** 只有最后一项可见时才算跟随；用户上滑后不再自动回到底部。 */
internal fun followsBottom(lastVisible: Int?, total: Int): Boolean =
    total > 0 && lastVisible != null && lastVisible >= total - 1

/**
 * 最后一项底部到“贴底位置”的像素距离。
 * 最后一项不可见表示远未到底；不能继续前滚时视为已在最底（含内容不足一屏）。
 */
internal fun latestDistancePx(
    totalItems: Int,
    lastVisibleIndex: Int?,
    lastVisibleBottomPx: Int,
    viewportEndPx: Int,
    bottomPaddingPx: Int,
    canScrollForward: Boolean,
): Int = when {
    totalItems <= 0 -> 0
    lastVisibleIndex != totalItems - 1 -> Int.MAX_VALUE
    !canScrollForward -> 0
    else -> (lastVisibleBottomPx + bottomPaddingPx - viewportEndPx).coerceAtLeast(0)
}

internal fun LazyListLayoutInfo.latestDistancePx(bottomPaddingPx: Int, canScrollForward: Boolean): Int {
    val last = visibleItemsInfo.lastOrNull()
    return latestDistancePx(
        totalItems = totalItemsCount,
        lastVisibleIndex = last?.index,
        lastVisibleBottomPx = last?.let { it.offset + it.size } ?: 0,
        viewportEndPx = viewportEndOffset,
        bottomPaddingPx = bottomPaddingPx,
        canScrollForward = canScrollForward,
    )
}

/** 贴底时记下可见行到末尾的实测距离。末项离屏后只复用相同索引和键，不能跨消息猜行高。 */
internal class TailGeometry {
    private var count=-1
    private var gaps=emptyMap<Pair<Int,Any>,Int>()

    fun distance(info: LazyListLayoutInfo, padding: Int, forward: Boolean): Int {
        val last=info.visibleItemsInfo.lastOrNull() ?: return info.latestDistancePx(padding,forward)
        val bottom=last.offset+last.size
        if (last.index==info.totalItemsCount-1) {
            count=info.totalItemsCount
            gaps=info.visibleItemsInfo.associate { (it.index to it.key) to (bottom-it.offset-it.size) }
            return info.latestDistancePx(padding,forward)
        }
        if (!forward) return 0
        if (count!=info.totalItemsCount) return Int.MAX_VALUE
        val rest=gaps[last.index to last.key] ?: return Int.MAX_VALUE
        return (bottom+rest+padding-info.viewportEndOffset).coerceAtLeast(0)
    }
}

/** 底部占用空间变大（键盘升起或输入胶囊变高）时，只有变化前本来在最新附近才回底。 */
internal fun shouldSnapToLatest(
    oldDistancePx: Int,
    oldRoomPx: Int,
    newRoomPx: Int,
    scrolling: Boolean,
    tailUnchanged: Boolean,
    tolerancePx: Int,
): Boolean = tailUnchanged && !scrolling && newRoomPx < oldRoomPx && oldDistancePx <= tolerancePx

internal fun backToLatestVisible(distancePx: Int, followsLatest: Boolean, thresholdPx: Int): Boolean =
    !followsLatest && distancePx > thresholdPx

/** 一次贴底触发后布局可能分两帧生效（胶囊先变高、列表后才重排），在未真正贴底前继续补滚。 */
internal fun shouldRetrySnap(
    pending: Boolean,
    hasChat: Boolean,
    distancePx: Int,
    scrolling: Boolean,
    tailUnchanged: Boolean,
): Boolean = pending && hasChat && !scrolling && tailUnchanged && distancePx > 0

/** 复制表格只取可见表头与单元格，不含内部 ID、别名或协议字段。 */
internal fun tableClipboardText(headers: List<String>, rows: List<List<String>>): String = buildString {
    append(headers.joinToString(" | "))
    rows.forEach { row ->
        append('\n')
        append(row.joinToString(" | "))
    }
}

@Composable
internal fun CopyTableButton(headers: List<String>, rows: List<List<String>>, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        QingjiIconButton(
            ActionIcon.Copy, "复制表格",
            onClick = {
                val clip = ClipData.newPlainText("表格", tableClipboardText(headers, rows))
                scope.launch { clipboard.setClipEntry(ClipEntry(clip)) }
            },
            modifier = Modifier.testTag("structured-copy-table"),
        )
    }
}
