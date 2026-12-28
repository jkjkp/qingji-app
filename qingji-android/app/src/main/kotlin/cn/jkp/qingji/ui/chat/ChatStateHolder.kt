package cn.jkp.qingji.ui.chat

import android.os.Bundle
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import cn.jkp.qingji.ui.navigation.RecordTarget

/**
 * 对话页状态持有者：收口会话选择、输入草稿、错误/提示、详情目标与列表位置锚点。
 * 可保存字段打包为 Bundle 交给 rememberSaveable，旋转/进程重建后仍停留在同一会话与详情页。
 */
@Stable
internal class ChatStateHolder(
    initial: String? = null,
    saved: Bundle? = null,
) {
    private var conversation by mutableStateOf(saved?.getString(KEY_SELECTED) ?: initial.orEmpty())
    var reference by mutableStateOf(saved?.getBundle(KEY_REFERENCE)?.let(DraftTarget::restore)
        ?.takeIf { it.cid == conversation })
    var selected: String
        get() = conversation
        set(value) {
            if (value == conversation) return
            reference = null
            if (conversation.isNotEmpty()) draft = ""
            amountQuestion = null
            error = ""
            conversation = value
        }
    var restoredSession by mutableStateOf(false)
    var history by mutableStateOf(saved?.getBoolean(KEY_HISTORY) ?: false)
    var draft by mutableStateOf(saved?.getString(KEY_DRAFT).orEmpty())
    var amountQuestion by mutableStateOf<Long?>(null)
    var amountFocusRequest by mutableLongStateOf(0L)
    var error by mutableStateOf("")
    var explained by mutableStateOf(saved?.getBoolean(KEY_EXPLAINED) ?: false)

    var detailKind by mutableStateOf(saved?.getString(KEY_DETAIL_KIND).orEmpty())
        private set
    var detailRecord by mutableLongStateOf(saved?.getLong(KEY_DETAIL_RECORD) ?: 0L)
        private set

    private val positions: Bundle = saved?.getBundle(KEY_POSITIONS) ?: Bundle()

    val detailOpen: Boolean get() = detailKind.isNotEmpty()

    fun detailTarget(): RecordTarget? = RecordTarget.fromKind(detailKind, detailRecord)

    fun openDetail(kind: String, id: Long) {
        detailKind = kind
        detailRecord = id
    }

    fun closeDetail() {
        detailKind = ""
        detailRecord = 0L
    }

    fun savedPosition(cid: String): Bundle? = positions.getBundle(cid)

    fun removePosition(cid: String) {
        positions.remove(cid)
    }

    /** 进入详情前记录列表锚点与分页上限，返回时按消息 ID 恢复位置。 */
    fun rememberPosition(cid: String, list: LazyListState, limit: Int, following: Boolean) {
        val first = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key is Long }
        if (cid.isEmpty() || first == null) return
        positions.putBundle(cid, Bundle().apply {
            putInt("limit", limit)
            putBoolean("bottom",following)
            putLong("message", first.key as? Long ?: 0L)
            putInt("index", first.index)
            putInt("offset",-first.offset)
        })
    }

    private fun snapshot(): Bundle = Bundle().apply {
        putString(KEY_SELECTED, selected)
        putBoolean(KEY_HISTORY, history)
        putString(KEY_DRAFT, draft)
        putBundle(KEY_REFERENCE, reference?.snapshot())
        putBoolean(KEY_EXPLAINED, explained)
        putString(KEY_DETAIL_KIND, detailKind)
        putLong(KEY_DETAIL_RECORD, detailRecord)
        putBundle(KEY_POSITIONS, positions)
    }

    companion object {
        private const val KEY_SELECTED = "selected"
        private const val KEY_HISTORY = "history"
        private const val KEY_REFERENCE = "reference"
        private const val KEY_DRAFT = "draft"
        private const val KEY_EXPLAINED = "explained"
        private const val KEY_DETAIL_KIND = "detailKind"
        private const val KEY_DETAIL_RECORD = "detailRecord"
        private const val KEY_POSITIONS = "positions"

        val Saver: Saver<ChatStateHolder, Bundle> = Saver(
            save = { it.snapshot() },
            restore = { ChatStateHolder(saved = it) },
        )
    }
}
