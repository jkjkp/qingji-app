package cn.jkp.qingji.core

import android.content.Context
import android.content.Intent

/** 深链入口契约：提醒与对话服务只依赖它构造跳转 Intent，不直接引用 MainActivity。 */
interface DeepLinkIntents {
    fun openReminderHealth(context: Context): Intent
    fun openTask(context: Context, taskId: Long): Intent
    fun openChat(context: Context, chatId: String): Intent
    fun fullScreenAlert(context: Context, key: String, title: String, text: String, taskId: Long): Intent
}

const val DEEP_LINK_TASK_ID = "taskId"
const val DEEP_LINK_CHAT_ID = "chat_id"
const val OPEN_REMINDER_HEALTH = "open_reminder_health"
const val ALERT_KEY = "alert_key"
const val ALERT_TITLE = "alert_title"
const val ALERT_TEXT = "alert_text"
