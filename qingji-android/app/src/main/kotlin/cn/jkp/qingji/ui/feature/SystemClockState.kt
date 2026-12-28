package cn.jkp.qingji.ui.feature

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.jkp.qingji.domain.ledger.currentMonth
import cn.jkp.qingji.domain.time.SystemTimeProvider
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** 跨业务域共享的本地日期与时区快照，前台恢复、系统时间变更及零点自动刷新，无后台轮询。 */
@Immutable
data class LocalCalendarState(
    val nowMillis: Long,
    val today: LocalDate,
    val month: YearMonth,
    val zone: ZoneId,
)

@Composable
fun rememberLocalCalendarState(): LocalCalendarState {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var state by remember { mutableStateOf(localCalendarNow()) }
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(context, lifecycle) {
        fun refresh() {
            state = localCalendarNow()
            revision++
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                refresh()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycle.addObserver(observer)
        onDispose {
            context.unregisterReceiver(receiver)
            lifecycle.removeObserver(observer)
        }
    }
    LaunchedEffect(revision) {
        val now = SystemTimeProvider.nowMillis()
        val zone = ZoneId.systemDefault()
        val next = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            .plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        delay((next - now).coerceAtLeast(1))
        state = localCalendarNow()
        revision++
    }
    return state
}

private fun localCalendarNow(): LocalCalendarState {
    val now = SystemTimeProvider.nowMillis()
    val zone = ZoneId.systemDefault()
    return LocalCalendarState(
        nowMillis = now,
        today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate(),
        month = currentMonth(now, zone),
        zone = zone,
    )
}
