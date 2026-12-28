package cn.jkp.qingji.domain.interaction

import org.json.JSONObject

/** 历史入口只传查询条件，不复用已读计数、标题建议、选择、写入授权或模型生成的正文。 */
internal data class ReviewAction(val query: String, val mode: Mode) {
    enum class Mode(val label: String) {
        Check("重新检查"), Next("下一页"), Preview("预览补齐"), Refresh("刷新预览")
    }

    fun request() = JSONObject().put("query",JSONObject(query))
        .put("preview",mode==Mode.Preview || mode==Mode.Refresh)
}
