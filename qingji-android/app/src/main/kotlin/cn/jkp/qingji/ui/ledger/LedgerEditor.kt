package cn.jkp.qingji.ui.ledger

import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.KeyboardTap
import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.domain.ledger.parseAmountFen
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.data.ledger.LedgerCategoryEntity
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.domain.ledger.occurredTime
import java.time.ZoneId
import cn.jkp.qingji.ui.components.TaskDateTimeRow
import cn.jkp.qingji.ui.components.qingjiChipColors

@Composable
internal fun LedgerEditor(
    type: String, refund: Boolean, amount: String, categoryId: Long, title: String, note: String, date: String, time: String,
    categories: List<LedgerCategoryEntity>, originalCategoryId: Long?, busy: Boolean,
    onType: (String) -> Unit, onRefund: (Boolean) -> Unit, onAmount: (String) -> Unit,
    onCategory: (Long) -> Unit, onTitle: (String) -> Unit, onNote: (String) -> Unit, onDate: (String) -> Unit, onTime: (String) -> Unit,
    onSave: (LedgerInput) -> Unit, onInvalid: (String) -> Unit,
) {
    var fxSnapshot by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val fx = remember(fxSnapshot) { fxSnapshot?.let { cn.jkp.qingji.domain.ledger.ForeignMoney.decode(it) } }
    val amountFocus = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TypeSegment(type, !busy, onType, onRefund)
        if (type == "income") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(refund, onRefund, enabled = !busy)
                Spacer(Modifier.width(4.dp))
                TextButton({ onRefund(!refund) }, enabled = !busy) { Text("这是退款（沿用原消费类别）") }
            }
        }
        OutlinedTextField(
            value = amount, onValueChange = onAmount, readOnly = fx != null,
            label = { Text("金额（元）") },
            prefix = {
                Text("¥", style = MaterialTheme.typography.headlineSmall, fontSize = 17.sp, fontWeight = FontWeight.Normal)
            },
            textStyle = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
            modifier = Modifier.fillMaxWidth().focusRequester(amountFocus).dismissKeyboardOutside(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            enabled = !busy,
            shape = RoundedCornerShape(12.dp),
        )
        ForeignAmount(fx, date, !busy) {
            fxSnapshot = it?.json()?.toString()
            onAmount(it?.let { value -> cn.jkp.qingji.domain.ledger.money(value.fen) }.orEmpty())
        }
        LedgerSectionHead("类别", Modifier.padding(top = 0.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            categories.filter { !it.isDeleted || it.id == originalCategoryId }.forEach { category ->
                CategoryChip(
                    name = category.name + if (category.isDeleted) "（已删除）" else "",
                    colorsName = category.name,
                    selected = categoryId == category.id,
                    enabled = !busy,
                ) { onCategory(category.id) }
            }
        }
        if (categories.none { !it.isDeleted }) {
            Text("还没有记账类别，先到「我的 → 标签」新建。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedTextField(
            value = title, onValueChange = onTitle,
            label = { Text("标题（可选）") },
            modifier = Modifier.fillMaxWidth().dismissKeyboardOutside(),
            singleLine = true,
            enabled = !busy,
            shape = RoundedCornerShape(12.dp),
        )
        OutlinedTextField(
            value = note, onValueChange = onNote,
            label = { Text("备注（可选）") },
            modifier = Modifier.fillMaxWidth().dismissKeyboardOutside(),
            enabled = !busy,
            shape = RoundedCornerShape(12.dp),
        )
        TaskDateTimeRow("发生", date, time, onDate, onTime)
        Spacer(Modifier.height(2.dp))
        Button(
            onClick = {
                try {
                    parseAmountFen(amount)
                } catch (e: IllegalArgumentException) {
                    onInvalid(e.message ?: "请输入有效金额")
                    amountFocus.requestFocus()
                    keyboard?.show()
                    return@Button
                }
                try {
                    val occurred = occurredTime(date, time, ZoneId.systemDefault())
                    focus.clearFocus()
                    onSave(LedgerInput(type, refund, amount, categoryId, note, occurred, title, fxSnapshot))
                } catch (_: java.time.DateTimeException) { onInvalid("发生时间无效") }
                catch (e: IllegalArgumentException) { onInvalid(e.message ?: "输入无效") }
            },
            enabled = !busy && (fx?.automatic != true || fx.requested.toString() == date),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).keyboardTap(KeyboardTap.KeepAndExecute),
            shape = RoundedCornerShape(50),
        ) { Text(if (busy) "正在保存…" else "保存账目") }
        Spacer(Modifier.height(8.dp))
    }
}

/** Even split segment for expense / income, matching the prototype's form control. */
@Composable
private fun TypeSegment(type: String, enabled: Boolean, onType: (String) -> Unit, onRefund: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(50))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        SegmentButton("支出", type == "expense", Modifier.weight(1f), enabled) { onType("expense"); onRefund(false) }
        SegmentButton("收入", type == "income", Modifier.weight(1f), enabled) { onType("income") }
    }
}

@Composable
private fun SegmentButton(text: String, selected: Boolean, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, enabled = enabled, modifier = modifier, shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun CategoryChip(name: String, colorsName: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val chip = qingjiChipColors(colorsName)
    Surface(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else chip.container,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else chip.content,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent),
        modifier = Modifier.heightIn(min = 44.dp),
    ) {
        Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text(name, style = MaterialTheme.typography.labelLarge)
        }
    }
}
