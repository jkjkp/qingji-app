package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.ledger.money
import org.json.*
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.sectionTitle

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
        FlowRow { ask.second.forEach { label -> OutlinedButton({ choose(label) }) { Text(label) } } }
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
    result.optJSONObject("chart_spec")?.let { chart ->
        val points = chart.getJSONArray("points")
        val max = (0 until points.length()).maxOfOrNull { kotlin.math.abs(points.getJSONObject(it).getLong("value")) }?.coerceAtLeast(1) ?: 1
        Text(chart.getString("label"),style=MaterialTheme.typography.sectionTitle)
        repeat(points.length()) { i ->
            val point = points.getJSONObject(i)
            val value = point.getLong("value")
            Text(point.getString("label")+"   ¥"+money(value))
            val fraction = java.math.BigDecimal.valueOf(value).abs().divide(java.math.BigDecimal.valueOf(max),5,java.math.RoundingMode.HALF_UP)
            Box(Modifier.fillMaxWidth(fraction.toFloat()).height(8.dp).background(MaterialTheme.colorScheme.primary))
        }
    }
}
