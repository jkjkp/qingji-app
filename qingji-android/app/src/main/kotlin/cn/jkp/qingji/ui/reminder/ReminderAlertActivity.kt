package cn.jkp.qingji.ui.reminder

import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import cn.jkp.qingji.AppUiPacks
import cn.jkp.qingji.MainDeepLinkIntents
import cn.jkp.qingji.data.settings.settingsStore
import cn.jkp.qingji.themeKey
import cn.jkp.qingji.uiStyleKey
import cn.jkp.qingji.ui.pack.DEFAULT_UI_PACK_ID
import kotlinx.coroutines.flow.map
import cn.jkp.qingji.core.ALERT_KEY
import cn.jkp.qingji.core.ALERT_TEXT
import cn.jkp.qingji.core.ALERT_TITLE
import cn.jkp.qingji.core.DEEP_LINK_TASK_ID
import cn.jkp.qingji.reminder.CAN_STOP
import cn.jkp.qingji.reminder.MORE_SNOOZE
import cn.jkp.qingji.reminder.alertAction
import cn.jkp.qingji.reminder.snoozeReminder
import cn.jkp.qingji.ui.theme.QingjiTheme
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

/** 锁屏提醒和通知「更多」共用，操作交给同一个私有广播接收器。 */
class ReminderAlertActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        showAlert(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showAlert(intent)
    }

    private fun showAlert(intent: Intent) {
        val key = intent.getStringExtra(ALERT_KEY) ?: run { finish(); return }
        val title = intent.getStringExtra(ALERT_TITLE).orEmpty()
        val text = intent.getStringExtra(ALERT_TEXT).orEmpty()
        val taskId = intent.getLongExtra(DEEP_LINK_TASK_ID, -1L)
        val testing = taskId < 0L
        val direct = !testing && intent.getBooleanExtra(MORE_SNOOZE, false)
        val canStop = intent.getBooleanExtra(CAN_STOP, false)
        setContent {
            var more by rememberSaveable(key, direct) { mutableStateOf(direct) }
            BackHandler(more && !direct) { more = false }
            val appearance by remember {
                applicationContext.settingsStore.data.map { it[uiStyleKey] to it[themeKey] }
            }.collectAsState(null to null)
            val pack = AppUiPacks.resolve(appearance.first ?: DEFAULT_UI_PACK_ID)
            val dark = when (appearance.second) {
                "深色" -> true
                "浅色" -> false
                else -> isSystemInDarkTheme()
            }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            QingjiTheme(dark, pack.themeSpec(dark), pack.componentOverrides) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.widthIn(max = 480.dp).fillMaxWidth()
                                .verticalScroll(rememberScrollState()).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(when {
                                testing -> "提醒保障"
                                more -> "稍后提醒"
                                else -> "待办提醒"
                            }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                            Text(text, style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(8.dp))
                            val control = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            if (testing) {
                                Button(onClick = {
                                    getSystemService(NotificationManager::class.java).cancel(key, 1)
                                    startActivity(MainDeepLinkIntents.openReminderHealth(this@ReminderAlertActivity))
                                    finish()
                                }, modifier = control) { Text("查看测试结果") }
                                TextButton(onClick = {
                                    getSystemService(NotificationManager::class.java).cancel(key, 1)
                                    finish()
                                }, modifier = control) { Text("关闭", fontWeight = SecondaryActionWeight) }
                                return@Column
                            }
                            if (more) {
                                SnoozeOptions(
                                    onSelect = { at -> snoozeReminder(key, at); finish() },
                                    onStop = if (canStop) ({ finishWith(key, "stop") }) else null,
                                    onCancel = { if (direct) finish() else more = false },
                                )
                                return@Column
                            }
                            Button(onClick = { finishWith(key, "complete") }, modifier = control) { Text("完成") }
                            OutlinedButton(onClick = { finishWith(key, "later") }, modifier = control) { Text("稍后 15 分钟") }
                            OutlinedButton(onClick = { more = true }, modifier = control) { Text("更多提醒时间") }
                            if (canStop) TextButton(onClick = { finishWith(key, "stop") }, modifier = control) {
                                Text("停止本次持续提醒")
                            }
                            TextButton(onClick = {
                                getSystemService(NotificationManager::class.java).cancel(key, 1)
                                startActivity(MainDeepLinkIntents.openTask(this@ReminderAlertActivity, taskId))
                                finish()
                            }, modifier = control) { Text("查看待办", fontWeight = SecondaryActionWeight) }
                        }
                    }
                }
            }
        }
    }

    private fun finishWith(key: String, action: String) {
        alertAction(this, key, action).send()
        finish()
    }
}
