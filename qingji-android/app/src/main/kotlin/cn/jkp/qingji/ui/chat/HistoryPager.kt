package cn.jkp.qingji.ui.chat

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.*
import cn.jkp.qingji.data.conversation.session.CHAT_WINDOW
import cn.jkp.qingji.data.conversation.session.ChatSlice
import cn.jkp.qingji.data.conversation.session.SessionMessage
import kotlinx.coroutines.*

internal enum class Direction { Initial, Earlier, Later, Refresh, Latest }
internal enum class PageStatus { Idle, Reading, Slow, Timeout, Failed, Stalled, More }
internal data class Positioned(val index: Int, val row: SessionMessage)

internal data class ReadingWindow(
    val slice: ChatSlice,
    val data: List<Positioned>,
    val chat: MappedChat,
) {
    val earlier get() = slice.start > 0
    val later get() = slice.end < slice.total
    val depth get() = maxOf(40,slice.total - slice.start)
}

private fun hasObservation(raw: String?): Boolean {
    if (raw==null || (!raw.contains("refs") && !raw.contains("chart_spec"))) return false
    return runCatching {
        val result=org.json.JSONObject(org.json.JSONObject(raw).getString("content"))
        result.has("chart_spec") || (result.optJSONArray("refs")?.length() ?: 0)>0
    }.getOrDefault(false)
}

private class NoProgress : Exception()

/** 首尾游标覆盖已扫描的内部行。空工具行不挤掉用户正在阅读的内容。 */
internal fun mergeHistory(
    cid: String, previous: ReadingWindow?, page: ChatSlice, direction: Direction,
): ReadingWindow {
    val old = previous?.slice
    val older = direction==Direction.Earlier
    val fresh = page.messages.asReversed()
    if (page.end-page.start!=fresh.size || page.start<0 || page.end>page.total) throw NoProgress()
    if ((1 until fresh.size).any { fresh[it-1].id>=fresh[it].id }) throw NoProgress()
    if (old!=null && (older || direction==Direction.Later)) {
        if (fresh.isEmpty() || (if (older) page.end!=old.start else page.start!=old.end)) throw NoProgress()
        val last = if (older) fresh.last().id else previous.data.lastOrNull()?.row?.id
        val first = if (older) previous.data.firstOrNull()?.row?.id else fresh.first().id
        if (last!=null && first!=null && last>=first) throw NoProgress()
    }
    val carry = if (direction==Direction.Initial || direction==Direction.Latest) emptyList()
        else previous?.data.orEmpty().filterNot { it.index in page.start until page.end }
    val linked = page.interactions.mapTo(hashSetOf()) { it.messageId }
    val added = fresh.mapIndexedNotNull { n,row ->
        if (row.role=="tool" && !hasObservation(row.payload)) return@mapIndexedNotNull null
        if (row.role=="assistant" && row.kind=="tool_call" && row.content.isNullOrBlank() && row.id !in linked &&
            row.payload?.contains("query_ledger")!=true) return@mapIndexedNotNull null
        Positioned(page.start+n,row)
    }
    val all = if (older) added + carry else carry + added
    val kept = if (older) all.take(CHAT_WINDOW) else all.takeLast(CHAT_WINDOW)
    val start = if (kept.size<all.size && !older) kept.first().index
        else if (carry.isEmpty() && !older && direction!=Direction.Later) page.start else minOf(old?.start ?: page.start,page.start)
    val end = if (kept.size<all.size && older) kept.last().index+1
        else if (older) requireNotNull(old).end else page.end
    val rows = kept.map { it.row }
    val mapped = (previous?.chat ?: MappedChat(cid, emptyList())).update(
        rows,page.interactions,page.cards.groupBy { it.batchId.orEmpty() })
    return ReadingWindow(page.copy(start=start,end=end,messages=emptyList()),kept,mapped)
}

/** 单一前台所有者。超时先结束界面状态并使请求失效，迟到的阻塞 I/O 不再有发布权。 */
internal class HistoryPager(
    private val cid: String, private val scope: CoroutineScope, private val initialDepth: Int,
    private val anchor: () -> Long?, private val timeout: Long = 10_000,
    private val read: suspend (end: Int?, size: Int, anchor: Long?) -> ChatSlice,
    private val publish: (ReadingWindow,Direction) -> Unit = { _,_ -> },
) {
    var window by mutableStateOf<ReadingWindow?>(null)
        private set
    var status by mutableStateOf(PageStatus.Idle)
        private set
    var direction by mutableStateOf(Direction.Initial)
        private set
    var loading by mutableStateOf(false)
        private set
    private var job: Job? = null
    private var sequence = 0L
    private var dirty by mutableStateOf(false)
    private var readMs = 0L
    private var mapMs = 0L
    private var from = 0 to 0
    val canLoad get() = !loading && status==PageStatus.Idle
    val failed get() = status in setOf(PageStatus.Failed,PageStatus.Timeout,PageStatus.Stalled)

    // 失败页或连续隐藏行等待用户决定时，保留旧锚点。新消息仍可显式直达。
    val newer get() = window?.later==true || (dirty && (failed || status==PageStatus.More))

    fun updated() {
        if (loading || failed || status==PageStatus.More) dirty = true
        else load(if (window==null) Direction.Initial else Direction.Refresh)
    }

    fun retry() = load(direction)
    fun cancel() {
        sequence++
        job?.cancel()
        loading = false
        status = PageStatus.Idle
    }

    fun load(way: Direction): Boolean {
        if (way==Direction.Latest) {
            cancel()
            dirty=false
        }
        val prior = window
        if (loading || cid.isEmpty() || (way==Direction.Earlier && prior?.earlier!=true) ||
            (way==Direction.Later && prior?.later!=true)) return false
        val id = ++sequence
        direction = way
        loading = true
        status = PageStatus.Idle
        val began = SystemClock.elapsedRealtime()
        readMs=0
        mapMs=0
        from=(prior?.slice?.start ?: 0) to (prior?.slice?.end ?: 0)
        var phase = "read"
        val timer = scope.launch {
            delay(300)
            if (id==sequence && loading) status=PageStatus.Reading
            delay(2700)
            if (id==sequence && loading) status=PageStatus.Slow
        }
        val deadline = scope.launch {
            delay(timeout)
            if (id==sequence && loading) {
                sequence++
                job?.cancel()
                timer.cancel()
                loading=false
                status=PageStatus.Timeout
                log(id,way,began,"timeout-$phase",0)
            }
        }
        job = scope.launch {
            var scanned = 0
            try {
                var base = prior
                var move = way
                var remaining = 12
                while (true) {
                    val old = base?.slice
                    val end = when (move) {
                        Direction.Earlier -> old!!.start
                        Direction.Later -> minOf(old!!.end+40,old.total)
                        Direction.Refresh -> old?.end?.takeIf { base.later || anchor()!=null }
                        else -> null
                    }
                    val size = when (move) {
                        Direction.Later -> end!!-old!!.end
                        Direction.Initial -> initialDepth.coerceIn(40, CHAT_WINDOW)
                        Direction.Refresh -> if (end!=null) minOf(40,end-old!!.start).coerceAtLeast(1) else
                            maxOf(40,old?.let { it.end-it.start } ?: 40).coerceAtMost(CHAT_WINDOW)
                        else -> 40
                    }
                    phase="read"
                    val reading=SystemClock.elapsedRealtime()
                    val page = read(end,size,if (move==Direction.Initial) anchor() else null)
                    ensureActive()
                    if (id!=sequence) return@launch
                    val mapping=SystemClock.elapsedRealtime()
                    readMs+=mapping-reading
                    scanned += page.messages.size
                    if (old!=null && (page.epoch!==old.epoch || page.total<old.total) && move!=Direction.Latest) {
                        base=null
                        move=Direction.Initial
                        continue
                    }
                    phase="map"
                    val result = withContext(Dispatchers.Default) { mergeHistory(cid,base,page,move) }
                    if (id!=sequence) return@launch
                    mapMs+=SystemClock.elapsedRealtime()-mapping
                    val earlier = move==Direction.Earlier
                    val boundary = if (earlier) result.earlier else result.later
                    val invisible = base!=null && (earlier || move==Direction.Later) &&
                        result.chat.entries == base.chat.entries
                    if (invisible && boundary && --remaining>0) {
                        base=result
                        yield()
                        continue
                    }
                    if (id!=sequence) return@launch
                    phase="publish"
                    publish(result,way)
                    window=result
                    status=if (invisible && boundary) PageStatus.More else PageStatus.Idle
                    break
                }
            } catch (e: CancellationException) {
                // 数据源主动取消与离开页面不同，仍在当前页面时允许立即重试。
                if (id==sequence && scope.isActive) status=PageStatus.Failed
                throw e
            } catch (e: Exception) {
                if (id==sequence) status=if (e is NoProgress) PageStatus.Stalled else PageStatus.Failed
            } finally {
                timer.cancel()
                deadline.cancel()
                if (id==sequence) {
                    loading=false
                    log(id,way,began,phase,scanned)
                    if (dirty && canLoad) { dirty=false; updated() }
                }
            }
        }
        return true
    }

    private fun log(id: Long, way: Direction, start: Long, phase: String, scanned: Int) {
        if (failed || Log.isLoggable("QingjiHistory",Log.DEBUG)) {
            Log.d("QingjiHistory","view=${System.identityHashCode(this)} request=$id direction=$way phase=$phase " +
                "from=${from.first}..${from.second} to=${window?.slice?.start}..${window?.slice?.end} " +
                "readMs=$readMs mapMs=$mapMs status=$status scanned=$scanned visible=${window?.chat?.entries?.size} ms=${SystemClock.elapsedRealtime()-start}")
        }
    }
}
