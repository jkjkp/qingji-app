package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.Flow

private data class FollowWindow(
    val roomPx: Int,
    val distancePx: Int,
    val tailId: Long?,
    val endIndex: Int,
    val hasChat: Boolean,
    val tailHeight: Int = 0,
)

@Composable
internal fun ChatScrollEffects(
    cid: String,
    state: ChatStateHolder,
    list: LazyListState,
    chat: List<ChatEntry>,
    headers: Int,
    endIndex: Int,
    hasEarlier: Boolean,
    partial: Flow<String>,
    followState: MutableState<Boolean>,
    newer: Boolean,
    pager: HistoryPager,
    rendered: ReadingWindow?,
    pagePosition: MutableState<Pair<Long,Int>?>,
) {
    var following by followState
    // 首次恢复先等待当前会话的数据。不能让列表刚创建时的顶部布局覆盖离开前的跟随状态。
    var restored by remember(cid) { mutableStateOf(false) }
    val density = LocalDensity.current
    val nearTolerancePx = with(density) { NearLatestTolerance.roundToPx() }
    val autoScrolling = remember(cid) { AtomicBoolean(false) }
    val hasNewer by rememberUpdatedState(newer)
    val currentEndIndex by rememberUpdatedState(endIndex)
    val currentTailId by rememberUpdatedState(chat.lastOrNull()?.id)
    val currentHasChat by rememberUpdatedState(chat.isNotEmpty())
    suspend fun snapToEnd() {
        autoScrolling.set(true)
        try {
            list.scrollToItem(currentEndIndex)
        } finally {
            autoScrolling.set(false)
            following = true
        }
    }
    LaunchedEffect(cid, chat.isNotEmpty()) {
        if (chat.isEmpty()) return@LaunchedEffect
        val anchor = state.savedPosition(cid)
        if (following) {
            snapToEnd()
        } else if (anchor != null) {
            val messageIndex = chat.indexOfFirst { it.id == anchor.getLong("message") }
            val target = if (messageIndex >= 0) headers + messageIndex else anchor.getInt("index").coerceAtMost(endIndex)
            list.scrollToItem(target, anchor.getInt("offset"))
        }
        restored = true
        snapshotFlow { list.isScrollInProgress to list.canScrollForward }
            .collect {
                when {
                    !list.canScrollForward && !hasNewer -> following = true
                    list.isScrollInProgress && !autoScrolling.get() -> following = false
                }
            }
    }
    // 允许首屏全为隐藏行。只有请求方确认受理后才记录锚点，定位不再负责解除忙碌。
    LaunchedEffect(pager, restored, rendered, headers, pager.canLoad) {
        if (!pager.canLoad || rendered == null || rendered !== pager.window || (!restored && chat.isNotEmpty())) return@LaunchedEffect
        // 跨页回到最新时，列表可能仍停在旧窗口的首行。先落到新窗口末尾，
        // 再判断是否需要往前翻页，避免旧位置触发 Earlier 并取消跟随。
        if (pager.direction == Direction.Latest && following && !newer && chat.isNotEmpty()) {
            snapToEnd()
        }
        pagePosition.value?.let { (key,offset) ->
            pagePosition.value=null
            val index=chat.indexOfFirst { it.id==key }
            // 第一项是固定页头时，LazyColumn 不会自动跟随被前插推开的第一条正文。
            if (index>=0 && (!list.isScrollInProgress || list.firstVisibleItemIndex<headers))
                list.scrollToItem(headers+index,offset)
        }
        snapshotFlow {
            val info=list.layoutInfo
            val items=info.visibleItemsInfo
            val first=items.firstOrNull { it.key is Long }
            val nearTop=(first?.index ?: 0)<=headers+(items.size/2).coerceIn(2,8)
            val nearEnd=(items.lastOrNull()?.index ?: -1)>=headers+chat.size-4
            when {
                chat.isEmpty() && hasEarlier -> Direction.Earlier
                items.isEmpty() -> null
                hasEarlier && nearTop && ((!following && list.canScrollForward) || !list.canScrollBackward) -> Direction.Earlier
                newer && nearEnd && (!nearTop || !list.canScrollForward) -> Direction.Later
                else -> null
            }
        }.collect { way ->
            if (way!=null && rendered === pager.window && pager.canLoad && pager.load(way)) {
                if (list.canScrollForward) following=false
            }
        }
    }
    LaunchedEffect(cid, chat.lastOrNull()?.id, endIndex, restored) {
        if (restored && !newer && following && chat.isNotEmpty() && !list.isScrollInProgress) {
            snapToEnd()
        }
    }
    // 流式输出逐片增长时继续跟随底部；只在行数/位置变化时滚动，不在组合期订阅 partial。
    LaunchedEffect(cid, restored) {
        if (!restored) return@LaunchedEffect
        partial.collect {
            if (following && !hasNewer && !list.isScrollInProgress && list.layoutInfo.totalItemsCount > 0) {
                snapToEnd()
            }
        }
    }
    // 键盘升起或输入胶囊变高会缩小底部可用空间；变化前在最新附近就贴底，浏览历史时不动。
    LaunchedEffect(cid, restored, nearTolerancePx) {
        if (!restored) return@LaunchedEffect
        var prev: FollowWindow? = null
        var pending = false
        var geometry=TailGeometry()
        // 使用 layoutInfo.afterContentPadding 与 LazyColumn 实际布局同帧同步，避免输入胶囊增高早一帧触发误清 pending。
        snapshotFlow {
            list.layoutInfo to FollowWindow(0, 0, currentTailId, currentEndIndex, currentHasChat)
        }.collect { (info, identity) ->
            val old = prev
            if (old?.tailId != identity.tailId) geometry = TailGeometry()
            val afterPad = info.afterContentPadding
            val now = identity.copy(
                roomPx = info.viewportSize.height - afterPad,
                tailHeight = info.visibleItemsInfo.lastOrNull { it.key==identity.tailId }?.size ?: 0,
                distancePx = geometry.distance(info, afterPad, list.canScrollForward),
            )
            prev = now
            val tailUnchanged = old != null && old.tailId == now.tailId && old.endIndex == now.endIndex
            when {
                // 末条消息内展开审阅不会增加行数。仍在跟随时让按钮完整露在悬浮输入框上方。
                old!=null && tailUnchanged && following && !hasNewer && !list.isScrollInProgress &&
                    old.tailHeight>0 && old.tailHeight<now.tailHeight && old.distancePx<=nearTolerancePx &&
                    now.distancePx>0 -> snapToEnd()
                old != null && !hasNewer && now.hasChat && shouldSnapToLatest(
                    oldDistancePx = old.distancePx,
                    oldRoomPx = old.roomPx,
                    newRoomPx = now.roomPx,
                    scrolling = list.isScrollInProgress,
                    tailUnchanged = tailUnchanged,
                    tolerancePx = nearTolerancePx,
                ) -> {
                    pending = true
                    snapToEnd()
                }
                !pending -> Unit
                !now.hasChat || list.isScrollInProgress || !tailUnchanged -> pending = false
                now.distancePx == 0 -> pending = false
                shouldRetrySnap(true, now.hasChat, now.distancePx, list.isScrollInProgress, tailUnchanged) -> snapToEnd()
            }
        }
    }
}

internal fun LazyListState.readingAnchor(): Pair<Long,Int>? =
    layoutInfo.visibleItemsInfo.firstOrNull { it.key is Long }?.let { it.key as Long to -it.offset }
