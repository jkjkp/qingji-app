package cn.jkp.qingji

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import cn.jkp.qingji.core.OPEN_REMINDER_HEALTH
import cn.jkp.qingji.core.ALERT_KEY
import cn.jkp.qingji.core.ALERT_TEXT
import cn.jkp.qingji.core.ALERT_TITLE
import cn.jkp.qingji.core.DEEP_LINK_CHAT_ID
import cn.jkp.qingji.core.DEEP_LINK_TASK_ID
import cn.jkp.qingji.core.DeepLinkIntents
import cn.jkp.qingji.ui.reminder.ReminderAlertActivity

/** 应用顶层实现的深链：唯一知道 MainActivity 与 extra key 的位置。 */
object MainDeepLinkIntents : DeepLinkIntents {
    override fun openReminderHealth(context: Context): Intent =
        Intent(context, MainActivity::class.java).putExtra(OPEN_REMINDER_HEALTH, true)

    override fun openTask(context: Context, taskId: Long): Intent =
        Intent(context, MainActivity::class.java)
            .setData("qingji://task/$taskId".toUri())
            .putExtra(DEEP_LINK_TASK_ID, taskId)

    override fun openChat(context: Context, chatId: String): Intent =
        Intent(context, MainActivity::class.java)
            .setData("qingji://chat/$chatId".toUri())
            .putExtra(DEEP_LINK_CHAT_ID, chatId)

    override fun fullScreenAlert(context: Context, key: String, title: String, text: String, taskId: Long): Intent =
        Intent(context, ReminderAlertActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(ALERT_KEY, key).putExtra(ALERT_TITLE, title).putExtra(ALERT_TEXT, text)
            .putExtra(DEEP_LINK_TASK_ID, taskId)
}
