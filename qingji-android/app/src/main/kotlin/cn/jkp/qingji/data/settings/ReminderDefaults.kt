package cn.jkp.qingji.data.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import cn.jkp.qingji.domain.task.ReminderPlan
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal val reminderDefaultsKey = stringPreferencesKey("task_reminder_defaults")

internal val Context.reminderDefaults: Flow<ReminderPlan?>
    get() = applicationContext.settingsStore.data.map { it[reminderDefaultsKey]?.let(ReminderPlan::decode) }
        .distinctUntilChanged()

internal suspend fun Context.setReminderDefaults(plan: ReminderPlan?) {
    require(plan?.items.orEmpty().none { it.anchor == "fixed" }) { "默认组合仅支持相对时间" }
    applicationContext.settingsStore.edit {
        if (plan == null) it.remove(reminderDefaultsKey) else it[reminderDefaultsKey] = plan.encode()
    }
}
