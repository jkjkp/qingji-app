package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.interaction.ReviewAction
import cn.jkp.qingji.domain.interaction.ReviewAction.Mode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONObject

@Composable
internal fun ReviewFooter(data: JSONObject, created: Long, enabled: Boolean, review: (ReviewAction)->Unit) {
    val query = data.optJSONObject("query") ?: return
    val time = remember(created) {
        Instant.ofEpochMilli(created).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }
    val actions = buildList {
        add(Mode.Check)
        if ((data.optJSONArray("items")?.length() ?: 0)>0) add(Mode.Preview)
        if (!data.isNull("next")) add(Mode.Next)
    }
    FlowRow(Modifier.fillMaxWidth(),itemVerticalAlignment=Alignment.CenterVertically) {
        Text(time,Modifier.padding(end=4.dp),style=MaterialTheme.typography.labelSmall,
            color=MaterialTheme.colorScheme.onSurfaceVariant)
        actions.forEach { mode ->
            TextButton(enabled=enabled,onClick={
                val scoped=JSONObject(query.toString())
                scoped.remove("result_handle")
                if (mode==Mode.Next) scoped.put("result_handle",data.getString("next"))
                if (mode==Mode.Preview) scoped.put("result_handle",data.opt("page"))
                review(ReviewAction(scoped.toString(),mode))
            }) { Text(mode.label) }
        }
    }
}
