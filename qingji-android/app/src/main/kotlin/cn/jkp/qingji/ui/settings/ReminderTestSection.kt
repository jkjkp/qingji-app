package cn.jkp.qingji.ui.settings

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.reminder.ReminderTestScheduler
import cn.jkp.qingji.reminder.TEST_GRACE
import cn.jkp.qingji.ui.components.QingjiButton
import cn.jkp.qingji.ui.components.QingjiOutlinedButton
import cn.jkp.qingji.ui.components.SettingsGroup
import cn.jkp.qingji.ui.theme.QingjiSpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun clockTime(time: Long) = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    .format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))

@Composable
internal fun ReminderTestSection(canNotify: Boolean) {
    val ctx = LocalContext.current.applicationContext
    var error by remember { mutableStateOf<String?>(null) }
    val latest by remember(ctx) {
        ReminderTestScheduler.latest(ctx).catch {
            Log.e("QingjiReminder", "读取测试结果失败", it)
            error = "暂时无法读取测试记录，请稍后重试。"
        }
    }.collectAsState(null)
    val trial = latest
    var now by remember(trial) { mutableLongStateOf(SystemTimeProvider.nowMillis()) }
    // 只在两个提示边界更新文案，触发事实仅由广播写入。
    LaunchedEffect(trial) {
        if (trial != null && trial.fired == null) {
            for (at in listOf(trial.planned, trial.planned + TEST_GRACE)) {
                delay((at - SystemTimeProvider.nowMillis()).coerceAtLeast(0))
                now = SystemTimeProvider.nowMillis()
            }
        }
    }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    fun runAction(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("QingjiReminder", "提醒测试操作失败", e)
                error = "未能完成操作，请检查权限和可用空间后重试。"
            } finally { busy = false }
        }
    }
    SettingsGroup("提醒测试") {
        Column(Modifier.fillMaxWidth().padding(QingjiSpacing.CardPadding),
            verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapMd)) {
            if (trial == null) {
                Text("1 分钟后发送测试提醒。请返回桌面并锁屏，测试不会创建待办。")
            } else {
                Text("计划时间　${clockTime(trial.planned)}", style = MaterialTheme.typography.bodyMedium)
                trial.fired?.let {
                    Text("触发时间　${clockTime(it)}", style = MaterialTheme.typography.bodyMedium)
                    val diff = it - trial.planned
                    Text("触发${if (diff < 0) "提前" else "延迟"} ${kotlin.math.abs(diff)} 毫秒 · 通知${if (trial.submitted == true) "已提交" else "未提交"}",
                        style = MaterialTheme.typography.bodyMedium)
                }
                Text(trial.advice(now))
                if (trial.submitted == true && trial.received == null &&
                    trial.fired != null && trial.fired - trial.planned > TEST_GRACE) {
                    Text("锁屏时是否收到了提醒？")
                }
                if (trial.submitted == true) {
                    if (trial.received == null) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm)) {
                            QingjiButton("正常收到", {
                                runAction { ReminderTestScheduler.feedback(ctx, trial.id, true) }
                            }, enabled = !busy)
                            QingjiOutlinedButton("没有收到", {
                                runAction { ReminderTestScheduler.feedback(ctx, trial.id, false) }
                            }, enabled = !busy)
                        }
                    } else Text(if (trial.received) "反馈：正常收到" else "反馈：没有收到",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (trial != null && trial.fired == null) {
                QingjiOutlinedButton("取消测试", { runAction { ReminderTestScheduler.cancel(ctx, trial.id) } },
                    Modifier.fillMaxWidth(), !busy)
            } else {
                if (!canNotify) Text("请先开启应用通知和待办提醒通知。", color = MaterialTheme.colorScheme.error)
                QingjiButton(if (trial == null) "开始测试" else "重新测试", {
                    runAction { ReminderTestScheduler.start(ctx) }
                }, Modifier.fillMaxWidth(), !busy && canNotify)
            }
        }
    }
}
