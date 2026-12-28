package cn.jkp.qingji.domain.chat

/**
 * 进入对话页时停在哪条会话：优先上次打开的；已被删除则取最近活跃的一条；
 * 一条会话都没有时返回空字符串，表示新会话。
 */
fun restoreSession(stored: String?, availableIds: List<String>): String =
    availableIds.firstOrNull { it == stored } ?: availableIds.firstOrNull() ?: ""
