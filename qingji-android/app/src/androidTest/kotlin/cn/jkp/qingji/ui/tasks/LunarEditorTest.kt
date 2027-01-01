package cn.jkp.qingji.ui.tasks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.ui.components.TaskDateTimeDialog
import cn.jkp.qingji.ui.theme.QingjiTheme
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class LunarEditorTest {
    @get:Rule val compose = createComposeRule()

    @Test fun lunarDatePreservesTimeAndLeapMonth() {
        var result = ""
        compose.setContent {
            QingjiTheme {
                TaskDateTimeDialog("时间","2025-07-25","10:30",{}, { date,time -> result = "$date $time" })
            }
        }
        compose.onNodeWithText("农历").performClick()
        compose.onNodeWithText("闰六月", substring = true).assertExists()
        compose.onNodeWithText("初二").performScrollTo().performClick()
        compose.onNodeWithText("公历 2025-07-26").assertExists()
        compose.onNodeWithText("确定").performClick()
        compose.runOnIdle { assertEquals("2025-07-26 10:30",result) }
    }

    @Test fun annualAndEvePreview() {
        val raw = mutableStateOf<String?>(null)
        compose.setContent {
            QingjiTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    RepeatEditor(raw.value, LocalDate.of(2026,9,25),"09:00") { raw.value = it }
                }
            }
        }
        compose.onNodeWithText("不重复").performClick()
        compose.onNodeWithText("每年（农历）").performClick()
        compose.onNodeWithText("2027-09-15", substring = true).assertExists()
        compose.onNodeWithText("设为除夕").performScrollTo().performClick()
        compose.runOnIdle {
            val rule = RepeatRule.decode(requireNotNull(raw.value))
            assertTrue(rule.matches(LocalDate.of(2027,2,5)))
        }
    }
}
