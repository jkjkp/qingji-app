package cn.jkp.qingji.ui.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.theme.QingjiTheme

@Preview(name = "浅色", showBackground = true)
@Preview(name = "深色", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ComponentsPreview() {
    QingjiTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                QingjiTopBar(title = "待办", actions = { QingjiOutlinedButton("操作", onClick = {}) })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QingjiButton("确认", onClick = {})
                    QingjiOutlinedButton("取消", onClick = {})
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QingjiFilterChip("全部", selected = true, onClick = {})
                    QingjiFilterChip("今天", selected = false, onClick = {})
                }
                QingjiTextField(value = "", onValueChange = {}, label = "标题", modifier = Modifier.fillMaxWidth())
                QingjiNavigationBar(items = listOf(
                    QingjiNavigationItem("待办", { Text("○") }, {}, true),
                    QingjiNavigationItem("我的", { Text("◇") }, {}, false),
                    QingjiNavigationItem("对话", { Text("□") }, {}, false),
                ))
                QingjiSurface(Modifier.fillMaxWidth()) {
                    Text("描边内容区域", modifier = Modifier.padding(16.dp))
                }
            }
        }
    }
}
