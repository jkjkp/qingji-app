package cn.jkp.qingji.ui.chat

import android.app.AlarmManager
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cn.jkp.qingji.rememberAppContainer
import cn.jkp.qingji.reminder.DeliveryReport
import cn.jkp.qingji.reminder.ReminderAction
import cn.jkp.qingji.reminder.Reminders
import cn.jkp.qingji.reminder.alertStore
import cn.jkp.qingji.reminder.reminderReport
import cn.jkp.qingji.ui.components.launchChannelSettings
import cn.jkp.qingji.ui.components.launchExactAlarmSettings
import cn.jkp.qingji.ui.components.launchNotificationSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** 回到前台时重新读权限。只观察最新回执，不因浏览历史触发排期。 */
@Composable
internal fun ReminderAnswer(block: ChatBlock.Text, receipt: ReminderReceipt, link: RecordLink, actions: ChatActions) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val repo = rememberAppContainer()?.proposals
    val scope = rememberCoroutineScope()
    var status by remember(receipt) { mutableStateOf(DeliveryReport(receipt.original)) }
    var syncing by remember(receipt) { mutableStateOf(false) }
    suspend fun refresh() {
        if (repo==null) return
        val row = repo.ofTurn(receipt.cid,receipt.turn).singleOrNull()
        status = when {
            row?.status!="done" || row.targetId!=link.id -> DeliveryReport("本次操作已失效，请查看当前记录。")
            else -> {
                val record = repo.current(row)
                if (record==null || JSONObject(row.payload).optJSONObject("saved")?.toString()!=record.toString())
                    DeliveryReport("记录已变化，请查看当前待办。")
                else context.reminderReport(link.id,record)
            }
        }
    }
    LaunchedEffect(receipt,owner,repo) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                context.alertStore.data.collect { refresh() }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = DeliveryReport("暂时无法核实排期，请查看待办。") }
        }
    }
    Answer(block.text.removeSuffix(receipt.original)+status.text, block.legacyWidgets) { actions.send(it) }
    DisableSelection {
        Row {
            TextButton(onClick={ actions.open(link.kind,link.id) }) { Text(link.label) }
            status.action?.let { action ->
                TextButton(enabled=!syncing,onClick={
                    when (action) {
                        ReminderAction.Notify -> launchNotificationSettings(context) { context.startActivity(it) }
                        ReminderAction.Channel -> launchChannelSettings(context) { context.startActivity(it) }
                        ReminderAction.Exact -> launchExactAlarmSettings(context,context.getSystemService(AlarmManager::class.java)) {
                            context.startActivity(it)
                        }
                        ReminderAction.Retry -> scope.launch {
                            syncing = true
                            try {
                                withContext(Dispatchers.IO) { Reminders.sync(context.applicationContext) }
                                refresh()
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { status = DeliveryReport("排期失败，请重试。",ReminderAction.Retry) }
                            finally { syncing = false }
                        }
                    }
                }) { Text(if (syncing) "正在排期" else action.label) }
            }
        }
    }
}
