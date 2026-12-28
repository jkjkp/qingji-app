package cn.jkp.qingji.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import cn.jkp.qingji.reminder.DeviceBrand
import cn.jkp.qingji.ui.components.*
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.DialogTitleWeight

internal val currentBrand get() = DeviceBrand.detect(Build.BRAND, Build.MANUFACTURER)

private data class Steps(val startup: String, val battery: String)

private fun steps(brand: DeviceBrand) = when (brand) {
    DeviceBrand.XIAOMI -> Steps(
        "在设置中进入「应用 → 权限管理 → 后台自启动」，打开轻记。也可在手机管家搜索「自启动管理」。",
        "进入「电池 → 轻记」，查看应用省电策略。若提醒经常延迟，可选择「无限制」。",
    )
    DeviceBrand.HUAWEI, DeviceBrand.HONOR -> Steps(
        "搜索「应用启动管理」或「启动管理」，找到轻记。关闭自动管理，在手动管理中开启「允许自启动」。",
        "在同一窗口勾选「允许后台活动」后点确定。若仍延迟，搜索「电池优化」，选择所有应用，检查轻记。",
    )
    DeviceBrand.OPPO -> Steps(
        "搜索「应用耗电管理」，选择轻记并打开「允许应用自启动」。部分版本在「自启动管理」中设置。",
        "在轻记的耗电管理中，检查「允许后台活动」或「允许完全后台行为」。",
    )
    DeviceBrand.VIVO -> Steps(
        "进入「应用与权限 → 权限管理 → 权限 → 自启动」，打开轻记。",
        "进入「电池 → 后台耗电管理」，选择轻记。若提醒经常延迟，可允许后台高耗电。",
    )
    DeviceBrand.REALME -> Steps(
        "进入「电池 → 应用耗电管理」，选择轻记，打开「允许自启动」。",
        "在轻记的应用耗电管理中，检查「允许后台活动」。",
    )
    DeviceBrand.OTHER -> Steps(
        "搜索「自启动」或「启动管理」，如果有此选项，请允许轻记自启动。找不到可跳过。",
        "打开轻记的应用详情，查看电池用量和后台限制。若提醒经常延迟，可允许后台运行。",
    )
}

@Composable
internal fun ManufacturerGuideScreen() {
    val ctx = LocalContext.current
    rememberReminderHealth()
    var brand by rememberSaveable { mutableStateOf(currentBrand) }
    var choosing by remember { mutableStateOf(false) }
    val guide = steps(brand)
    Column(
        Modifier.fillMaxWidth().testTag("guide").verticalScroll(rememberScrollState())
            .padding(QingjiSpacing.PageHorizontal),
        verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapLg),
    ) {
        SettingsGroup("选择手机品牌") {
            SettingsRow(brand.label, trailingText = "切换品牌", showChevron = true, onClick = { choosing = true })
        }
        Text("菜单名称随系统版本变化。找不到时可在系统设置中搜索下方关键词。轻记无法直接检查厂商开关。",
            style = MaterialTheme.typography.bodyMedium)
        SettingsGroup("1  允许自启动") {
            SettingsRow("打开系统设置", subtitle = guide.startup, showChevron = true, onClick = {
                launchReminderSettings(ctx, Intent(Settings.ACTION_SETTINGS), ctx::startActivity)
            })
        }
        SettingsGroup("2  检查后台限制") {
            SettingsRow("打开应用详情", subtitle = guide.battery, showChevron = true, onClick = {
                launchReminderSettings(ctx, null, ctx::startActivity)
            })
        }
        SettingsGroup("3  检查锁屏通知") {
            SettingsRow("打开通知设置", subtitle = "查看「待办提醒」的声音、锁屏显示与悬浮通知，同时检查勿扰模式。",
                showChevron = true, onClick = { launchNotificationSettings(ctx, ctx::startActivity) })
        }
        Text("可选：如果清理最近任务后提醒经常延迟，可在最近任务中尝试锁定轻记。放宽后台限制可能增加耗电。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text("选择手机品牌", fontWeight = DialogTitleWeight) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DeviceBrand.entries.forEach { option ->
                    SettingsRow(option.label, trailingText = if (brand == option) "已选" else null,
                        onClick = { brand = option; choosing = false })
                }
            }
        },
        confirmButton = { TextButton({ choosing = false }) { Text("取消", fontWeight = SecondaryActionWeight) } },
    )
}
