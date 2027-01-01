package cn.jkp.qingji.ui.ledger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.ledger.*
import cn.jkp.qingji.rememberAppContainer
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
internal fun ForeignAmount(fx: ForeignMoney?, day: String, enabled: Boolean, apply: (ForeignMoney?) -> Unit) {
    var show by rememberSaveable { mutableStateOf(false) }
    TextButton({ show = true }, enabled = enabled) {
        Text(if (fx == null) "用外币记账" else "${fx.originalText} · ${fx.rateText}  编辑")
    }
    if (fx?.automatic == true && fx.requested.toString() != day) {
        Text("日期已变，请重新换算。", color = MaterialTheme.colorScheme.error)
    }
    if (!show) return
    val service = rememberAppContainer()?.ledger?.exchangeRates
    val scope = rememberCoroutineScope()
    var currency by rememberSaveable { mutableStateOf(fx?.currency ?: "USD") }
    var original by rememberSaveable { mutableStateOf(fx?.original.orEmpty()) }
    var mode by rememberSaveable { mutableStateOf(fx?.provider ?: "Frankfurter") }
    var rate by rememberSaveable { mutableStateOf(if (mode=="manual") fx?.rate.orEmpty() else "") }
    var actual by rememberSaveable { mutableStateOf(fx?.actual.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember(currency,original,mode,rate,actual,day) { mutableStateOf<ForeignMoney?>(null) }
    fun calculate() {
        busy = true
        error = null
        scope.launch {
            try {
                val code = foreignCode(currency)
                originalValue(code,original)
                preview = when (mode) {
                    "manual" -> ForeignMoney(code,original,mode,rate=rate)
                    "actual" -> ForeignMoney(code,original,mode,actual=actual)
                    else -> requireNotNull(service).lookup(code,LocalDate.parse(day)).convert(original)
                }
            } catch (e: IllegalArgumentException) {
                error = e.message ?: "请核对币种和金额。"
            } finally { busy = false }
        }
    }
    AlertDialog(
        onDismissRequest = { show = false },
        title = { Text("外币折算") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(currency,{ currency = it.trim().uppercase().take(3) },
                    label = { Text("币种代码，如 USD、HKD、JPY") }, enabled = !busy, singleLine = true)
                OutlinedTextField(original,{ original = it.trim() },label = { Text("原币金额") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), enabled = !busy, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((key,label) in listOf("Frankfurter" to "自动", "manual" to "手动汇率", "actual" to "实际扣款")) {
                        FilterChip(mode==key, { mode = key; error = null }, { Text(label) }, enabled = !busy)
                    }
                }
                when (mode) {
                    "manual" -> OutlinedTextField(rate,{ rate = it.trim() },label = { Text("1 $currency 折合人民币（元）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    "actual" -> OutlinedTextField(actual,{ actual = it.trim() },label = { Text("实际人民币金额（元）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    else -> Text("按 $day 的参考汇率折算，实际扣款以账单为准。仅向 Frankfurter 查询币种和日期。",style = MaterialTheme.typography.bodySmall)
                }
                preview?.let {
                    Text((if (it.automatic) "约 " else "") + "¥" + money(it.fen), style = MaterialTheme.typography.titleLarge)
                    Text(it.rateText, style = MaterialTheme.typography.bodyMedium)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (fx != null) TextButton({ show = false; apply(null) }, enabled = !busy) { Text("改用人民币重新填写") }
            }
        },
        confirmButton = {
            TextButton({
                val value = preview
                if (value == null) calculate() else { show = false; apply(value) }
            }, enabled = !busy) { Text(if (busy) "查询中…" else if (preview == null) "换算" else "使用此金额") }
        },
        dismissButton = { TextButton({ show = false }) { Text("取消") } },
    )
}
