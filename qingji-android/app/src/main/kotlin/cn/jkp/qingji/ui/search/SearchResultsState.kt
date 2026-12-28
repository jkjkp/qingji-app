package cn.jkp.qingji.ui.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.data.search.SearchCursor
import cn.jkp.qingji.domain.search.SearchItem
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.SearchQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class SearchResultsState(
    private val repository: SearchRepository,
    private val scope: CoroutineScope,
    initial: SearchQuery,
    private var restoredSize: Int,
) {
    var results by mutableStateOf<List<SearchItem>>(emptyList())
        private set
    var counts by mutableStateOf<Map<SearchKind, Int>>(emptyMap())
        private set
    var total by mutableIntStateOf(0)
        private set
    var phase by mutableStateOf(if (initial.isEmpty) SearchPhase.Idle else SearchPhase.Loading)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var moreFailed by mutableStateOf(false)
        private set
    private var runId by mutableIntStateOf(0)
    private var debouncedText by mutableStateOf(initial.text)

    private var cursor: SearchCursor? = null
    private var loadedQuery: SearchQuery? by mutableStateOf(null)
    fun isLoaded(query: SearchQuery) = phase == SearchPhase.Results && loadedQuery == query
    private var shownQuery: SearchQuery? = initial
    private var counted: SearchQuery? = null

    fun invalidateCounts() {
        counted = null
        runId++
    }

    fun skipDebounce(text: String) {
        debouncedText = text
    }

    fun retryMore(query: SearchQuery) {
        moreFailed = false
        loadMore(query)
    }

    fun loadMore(query: SearchQuery) {
        if (query != loadedQuery || phase != SearchPhase.Results) return
        if (loadingMore || moreFailed || results.isEmpty() || results.size >= total) return
        val myRun = runId
        loadingMore = true
        scope.launch {
            try {
                val page = repository.page(query, cursor)
                if (myRun == runId) {
                    cursor = page.cursor
                    if (page.items.isEmpty()) total = results.size else results = results + page.items
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (myRun == runId) moreFailed = true
            } finally {
                if (myRun == runId) loadingMore = false
            }
        }
    }

    suspend fun refresh(query: SearchQuery) {
        val myRun = ++runId
        loadingMore = false
        loadedQuery = null
        if (query.isEmpty) {
            counted = null
            shownQuery = null
            restoredSize = 0
            debouncedText = ""
            results = emptyList()
            counts = emptyMap()
            total = 0
            phase = SearchPhase.Idle
            error = null
            return
        }
        if (query.hasKeyword) {
            if (query.text != debouncedText) {
                delay(300)
                debouncedText = query.text
            }
        } else {
            debouncedText = ""
        }
        // 连续放宽搜索条件时沿用空态操作，避免进度圈短暂替换下一个按钮。
        val keepEmpty = phase == SearchPhase.Empty || phase == SearchPhase.Refreshing
        phase = if (results.isEmpty() && !keepEmpty) SearchPhase.Loading else SearchPhase.Refreshing
        try {
            // 只统计当前范围。相对日期和逾期条件随时间变化。
            val reusable = query.filters.time == null && query.filters.todoStatus == null
            val newCounts = if (reusable && query == counted) counts else repository.counts(query, locked = true)
            // 从详情返回后恢复已加载范围和列表位置。
            val limit = if (shownQuery == query) maxOf(results.size, restoredSize, SearchRepository.PAGE_SIZE)
                else SearchRepository.PAGE_SIZE
            val page = repository.page(query, limit = limit)
            if (myRun != runId) return
            restoredSize = 0
            counted = query.takeIf { reusable }
            cursor = page.cursor
            shownQuery = query
            loadedQuery = query
            counts = newCounts
            total = newCounts.values.sum()
            results = page.items
            error = null
            moreFailed = false
            phase = if (page.items.isEmpty()) SearchPhase.Empty else SearchPhase.Results
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (myRun == runId) {
                phase = SearchPhase.Error
                error = e.message ?: "搜索失败，请重试"
            }
        }
    }
}
