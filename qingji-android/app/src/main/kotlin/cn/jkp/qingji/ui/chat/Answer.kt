package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.agent.structured.chartView
import org.json.*
import cn.jkp.qingji.ui.theme.metadata

internal fun question(text: String): Pair<String,List<String>>? = try {
    val parser = JSONTokener(text)
    val obj = parser.nextValue() as JSONObject
    require(parser.nextClean() == 0.toChar() && obj.getString("type") == "ask_user")
    val opts = obj.getJSONArray("options")
    require(opts.length() in 2..4)
    val labels = (0 until opts.length()).map { (opts.getJSONObject(it).get("label") as String).also { s -> require(s.isNotBlank()) } }
    (obj.get("question") as String).also { require(it.isNotBlank()) } to labels
} catch (_: Exception) { null }

@Composable
internal fun Answer(text: String, legacyWidgets: Boolean = true, choose: (String)->Unit) {
    val ask = remember(text, legacyWidgets) { if (legacyWidgets) question(text) else null }
    if (ask != null) {
        Text(ask.first)
        DisableSelection {
            FlowRow { ask.second.forEach { label -> OutlinedButton({ choose(label) }) { Text(label) } } }
        }
        return
    }
    var code = false
    text.lines().forEach { line ->
        if (line.startsWith("```")) code = !code
        else if (code) Text(line,fontFamily=FontFamily.Monospace,modifier=Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(6.dp))
        else {
            val heading = line.startsWith("#")
            val content = line.trimStart('#').trimStart().replace(Regex("^[-*] "),"• ")
            Text(buildAnnotatedString {
                content.split("**").forEachIndexed { i,part ->
                    if (i % 2 == 1) withStyle(SpanStyle(fontWeight=FontWeight.SemiBold)) { append(part) } else append(part)
                }
            },style=if (heading) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
internal fun Observation(raw: String,open: (String,Long)->Unit) = Observation(raw,open,{},false,0L)

@Composable
internal fun Observation(raw: String,open: (String,Long)->Unit,
    review: (cn.jkp.qingji.domain.interaction.ReviewAction)->Unit, enabled: Boolean, created: Long) {
    val result = remember(raw) {
        runCatching { JSONObject(JSONObject(raw).getString("content")) }.getOrNull()
    } ?: return
    RecordSources(result,open)
    if (result.optString("audit")=="title") ReviewFooter(result,created,enabled,review)
    remember(result) { result.optJSONObject("chart_spec")?.chartView() }?.let { chart ->
        ChartBlock(chart, chart.styles.single())
    }
}
