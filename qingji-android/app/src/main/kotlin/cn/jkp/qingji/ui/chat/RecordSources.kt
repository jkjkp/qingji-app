package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.interaction.recordName
import cn.jkp.qingji.domain.ledger.money
import org.json.JSONArray
import org.json.JSONObject

/** 暂存的协议行不改动。按当前回答的实际对象聚合引用，图表继续独立展示。 */
internal fun combineSources(sources: List<ChatBlock>): List<ChatBlock> {
    if (sources.size<2) return sources
    val other=mutableListOf<ChatBlock>()
    val records=linkedMapOf<Pair<String,Long>,Pair<JSONObject,JSONObject>>()
    for (block in sources) {
        val data=(block as? ChatBlock.Observation)?.let {
            runCatching { JSONObject(JSONObject(it.payload).getString("content")) }.getOrNull()
        }
        val refs=data?.optJSONArray("refs")
        if (refs==null) {
            other+=block
            continue
        }
        repeat(refs.length()) { i ->
            val ref=refs.getJSONObject(i)
            val item=data.optJSONArray("items")?.optJSONObject(i) ?: JSONObject()
            records.putIfAbsent(ref.getString("kind") to ref.getLong("id"),ref to item)
        }
        if (data.has("chart_spec")) {
            data.remove("refs")
            other+=ChatBlock.Observation("chart-${block.id}",JSONObject().put("content",data.toString()).toString())
        }
    }
    if (records.isNotEmpty()) {
        val data=JSONObject().put("refs",JSONArray(records.values.map { it.first }))
            .put("items",JSONArray(records.values.map { it.second }))
        other+=ChatBlock.Observation(sources.first().id,JSONObject().put("content",data.toString()).toString())
    }
    return other
}

private data class Source(val kind: String,val id: Long,val title: String,val detail: String)

private fun sources(result: JSONObject): List<Source> {
    val refs=result.optJSONArray("refs") ?: return emptyList()
    return (0 until refs.length()).mapNotNull { i ->
        val ref=refs.optJSONObject(i) ?: return@mapNotNull null
        val kind=ref.optString("kind")
        val id=ref.optLong("id")
        if (kind !in setOf("LEDGER","TODO","IDEA") || id<=0) return@mapNotNull null
        val item=result.optJSONArray("items")?.optJSONObject(i) ?: JSONObject()
        val title=if (item.optBoolean("missing_title")) {
            (item.opt("note") as? String)?.takeIf { it.isNotBlank() } ?: "未填写标题"
        } else item.recordName().ifBlank { "查看记录" }
        val detail=listOfNotNull(if (item.optBoolean("missing_title") && !(item.opt("note") as? String).isNullOrBlank()) "标题未填，以上为备注" else null,
            item.opt("occurred_date") as? String, item.opt("due") as? String,
            item.opt("category") as? String, if (item.has("amount_fen")) "¥"+money(item.optLong("amount_fen")) else null)
        Source(kind,id,title,detail.joinToString(" · "))
    }.distinctBy { it.kind to it.id }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecordSources(result: JSONObject, open: (String,Long)->Unit) {
    val records=remember(result) { sources(result) }
    if (records.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val single=records.singleOrNull()
    val title=when {
        result.optString("audit")=="title" -> "查看本页 ${records.size} 笔缺标题账目"
        single==null && records.all { it.kind=="LEDGER" } -> "${records.size} 条相关账目"
        else -> "${records.size} 条相关记录"
    }
    TextButton(onClick={ expanded=!expanded },modifier=Modifier.testTag("observation-ref-toggle")
        .semantics { stateDescription=if (expanded) "已展开" else "已收起" }) {
        Text(if (expanded && single!=null) "收起" else title)
        Spacer(Modifier.width(6.dp))
        Text(if (expanded && single!=null) "⌃" else "›")
    }
    if (expanded) {
        if (single!=null) SourceRow(single) { open(single.kind,single.id) }
        else ModalBottomSheet(onDismissRequest={expanded=false}) {
            Text(title,Modifier.padding(horizontal=20.dp),style=MaterialTheme.typography.titleMedium)
            LazyColumn(contentPadding=PaddingValues(16.dp)) {
                items(records,key={"${it.kind}:${it.id}"}) { record ->
                    SourceRow(record) { expanded=false; open(record.kind,record.id) }
                }
            }
        }
    }
}

@Composable
private fun SourceRow(source: Source, click: ()->Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(role=Role.Button,onClick=click)
        .padding(horizontal=8.dp,vertical=10.dp),verticalArrangement=Arrangement.Center) {
        Text(source.title,style=MaterialTheme.typography.bodyLarge)
        if (source.detail.isNotBlank()) Text(source.detail,style=MaterialTheme.typography.bodySmall,
            color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
