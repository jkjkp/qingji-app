package cn.jkp.qingji.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 录制轻记的核心启动与浏览路径，生成 Release 使用的 Baseline Profile：
 * 冷启动 → 待办列表滑动 → 我的页热力图 → 账单页 → 对话页加载历史。
 * 只做只读浏览，不发送消息、不写入记录、不点确认卡，避免改动设备上的业务数据。
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun collectCoreJourney() {
        rule.collect(
            packageName = "cn.jkp.qingji",
            includeInStartupProfile = true,
        ) {
            pressHome()
            startActivityAndWait()
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            device.wait(Until.hasObject(By.text("待办")), 5_000)

            // 待办首页：上下滑动列表，覆盖列表滚动与行项绘制。
            repeat(2) {
                device.swipe(540, 1700, 540, 600, 20)
                device.swipe(540, 600, 540, 1700, 20)
            }

            // 我的页：加载真实活动统计并横滑热力图。
            device.findObject(By.text("我的")).click()
            device.wait(Until.hasObject(By.desc("最近十二个月活动热力图，点格子查看当天操作，长按滑动预览活动")), 5_000)
            repeat(2) {
                device.swipe(900, 900, 200, 900, 15)
                device.swipe(200, 900, 900, 900, 15)
            }

            // 账单页：打开月度流水页后返回，不点新增/编辑。
            device.findObject(By.text("账单")).click()
            device.wait(Until.hasObject(By.desc("新增账目")), 5_000)
            device.waitForIdle()
            device.findObject(By.text("‹ 返回")).click()
            device.wait(Until.hasObject(By.desc("最近十二个月活动热力图，点格子查看当天操作，长按滑动预览活动")), 5_000)

            // 对话页：恢复上次会话并加载历史消息，不发送输入。
            device.findObject(By.text("对话")).click()
            device.waitForIdle()
            // 等首屏内容稳定后再切回待办，补充一次标签切换路径。
            device.wait(Until.hasObject(By.text("待办")), 5_000)
            device.findObject(By.text("待办")).click()
            device.wait(Until.hasObject(By.text("进行中")), 5_000)
            device.waitForIdle()
        }
    }
}
