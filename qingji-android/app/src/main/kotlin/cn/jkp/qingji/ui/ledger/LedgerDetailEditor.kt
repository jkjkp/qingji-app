package cn.jkp.qingji.ui.ledger

import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.data.ledger.LedgerCategoryEntity
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.domain.ledger.occurredTime
import cn.jkp.qingji.domain.ledger.parseAmountFen
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.KeyboardTap
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.TaskDateTimeDialog
import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.expenseColor
import cn.jkp.qingji.ui.theme.incomeColor
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun LedgerDetailEditor(
    original: LedgerInput,
    categories: List<LedgerCategoryEntity>,
    busy: Boolean,
    onClose: () -> Unit,
    onSave: (LedgerInput) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    message: String? = null,
) {
    val zone = remember { ZoneId.systemDefault() }
    val initial = remember(original.occurredTime) { Instant.ofEpochMilli(original.occurredTime).atZone(zone) }
    val initialDate = initial.toLocalDate().toString()
    val initialTime = initial.toLocalTime().withSecond(0).withNano(0).toString()
    var date by rememberSaveable { mutableStateOf(initialDate) }
    var time by rememberSaveable { mutableStateOf(initialTime) }
    var income by rememberSaveable { mutableStateOf(original.type == "income") }
    var refund by rememberSaveable { mutableStateOf(original.refund) }
    var fxSnapshot by rememberSaveable { mutableStateOf(original.fxSnapshot) }
    val fx = remember(fxSnapshot) { fxSnapshot?.let { cn.jkp.qingji.domain.ledger.ForeignMoney.decode(it) } }
    val amountField = rememberTextFieldState(original.amount)
    val amount = amountField.text.toString()
    var categoryId by rememberSaveable { mutableLongStateOf(original.categoryId) }
    val title = rememberTextFieldState(original.title)
    val note = rememberTextFieldState(original.note)
    var showCategories by rememberSaveable { mutableStateOf(false) }
    var showTime by rememberSaveable { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val type = if (income) "income" else "expense"
    val current = categories.find { it.id == categoryId }
    val validCategory = current != null && (!current.isDeleted || categoryId == original.categoryId)
    val originalFen = remember(original.amount) { parseAmountFen(original.amount) }
    val (amountFen, error) = remember(amount) {
        try {
            parseAmountFen(amount) to null
        } catch (e: IllegalArgumentException) {
            null to (e.message ?: "请输入有效金额")
        }
    }
    val timeChanged = date != initialDate || time != initialTime
    val dirty = fxSnapshot != original.fxSnapshot || timeChanged || type != original.type || refund != original.refund ||
        categoryId != original.categoryId || note.text.toString().trim() != original.note ||
        title.text.toString().trim() != original.title || amountFen != originalFen
    val canSave = dirty && error == null && validCategory &&
        (fx?.automatic != true || fx.requested.toString() == date)
    fun leave() {
        if (!busy) {
            focus.clearFocus()
            if (dirty) discard = true else onClose()
        }
    }
    fun save() {
        focus.clearFocus()
        // 仅修改备注等字段时，保留原始发生时间的秒和毫秒。
        val at = if (timeChanged) occurredTime(date, time, zone) else original.occurredTime
        onSave(LedgerInput(type, refund, amount, categoryId, note.text.toString(), at, title.text.toString(), fxSnapshot))
    }
    BackHandler(onBack = ::leave)
    Column(modifier.fillMaxWidth().imePadding()) {
        LedgerDetailBar(
            busy = busy,
            onBack = ::leave,
            onDelete = { focus.clearFocus(); onDelete() },
        )
        message?.let {
            Text(it, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = QingjiSpacing.PageHorizontal, vertical = QingjiSpacing.GapSm))
        }
        val scroll = rememberScrollState()
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)
                .padding(horizontal = QingjiSpacing.PageHorizontal, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            EntryTypeSwitch(income, !busy) {
                income = it
                if (!it) refund = false
            }
            Spacer(Modifier.height(12.dp))
            EntryAmount(amountField, income, !busy && fx == null, scroll.viewportSize)
            ForeignAmount(fx, date, !busy) {
                fxSnapshot = it?.json()?.toString()
                val value = it?.let { result -> cn.jkp.qingji.domain.ledger.money(result.fen) }.orEmpty()
                amountField.edit { replace(0,length,value) }
            }
            if (error != null) Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(24.dp))
            EntryDetails(
                current, income, refund, date, time, title, note, !busy, scroll.viewportSize,
                onCategory = { focus.clearFocus(); showCategories = true },
                onDate = { focus.clearFocus(); showTime = true },
                onRefund = { refund = it },
            )
            if (current != null && !validCategory) Text("此类别已删除，请重新选择", color = MaterialTheme.colorScheme.error)
        }
        // 保存固定在页面底部，与待办详情一致；键盘展开时停在键盘上方。
        Box(
            Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal)
                .padding(top = 8.dp, bottom = 16.dp),
        ) {
            Button(
                onClick = ::save,
                enabled = canSave && !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .keyboardTap(if (canSave) KeyboardTap.DismissAndExecute else KeyboardTap.KeepAndExecute),
                shape = RoundedCornerShape(50),
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        Modifier.size(20.dp).semantics { contentDescription = "正在保存" },
                        color = LocalContentColor.current, strokeWidth = 2.dp,
                    )
                } else Text("保存")
            }
        }
    }
    if (showCategories) EntryCategorySheet(
        categories.filter { !it.isDeleted || it.id == original.categoryId },
        categoryId,
        onDismiss = { showCategories = false },
        onSelect = { categoryId = it; showCategories = false },
    )
    if (showTime) TaskDateTimeDialog(
        label = "发生", date = date, time = time, allowClear = false, requireTime = true,
        onDismiss = { showTime = false },
        onConfirm = { day, clock -> date = day; time = clock; showTime = false },
    )
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text("放弃这次修改？") },
        confirmButton = { TextButton(onClick = onClose) { Text("放弃修改", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("继续编辑") } },
    )
}

@Composable
private fun EntryTypeSwitch(income: Boolean, enabled: Boolean, onSelect: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Row(Modifier.widthIn(min = 176.dp).selectableGroup().background(colors.outlineVariant.copy(alpha = .6f), shape)) {
        listOf("支出", "收入").forEachIndexed { index, label ->
            val selected = income == (index == 1)
            Box(
                Modifier.widthIn(min = 88.dp).heightIn(min = 48.dp).clip(shape)
                    .selectable(selected, enabled, Role.RadioButton) { onSelect(index == 1) }
                    .padding(4.dp).then(if (selected) Modifier.background(colors.surface, shape) else Modifier)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge,
                    color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
            }
        }
    }
}

/** 键盘动画和备注换行都会改变可见范围，布局稳定后再定位完整输入行。 */
@Composable
internal fun Modifier.ledgerField(viewport: Int): Modifier {
    val target = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    var height by remember { mutableIntStateOf(0) }
    LaunchedEffect(viewport, height, focused) {
        if (focused && viewport > 0 && height > 0) {
            withFrameNanos { }
            withFrameNanos { }
            target.bringIntoView()
        }
    }
    return bringIntoViewRequester(target).onSizeChanged { height = it.height }
        .onFocusChanged { focused = it.isFocused }.dismissKeyboardOutside()
}

@Composable
private fun EntryAmount(state: TextFieldState, income: Boolean, enabled: Boolean, viewport: Int) {
    val color = if (income) incomeColor() else expenseColor()
    val focus = LocalFocusManager.current
    BasicTextField(
        state = state,
        enabled = enabled,
        lineLimits = TextFieldLineLimits.SingleLine,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "金额（元）" }.ledgerField(viewport),
        textStyle = MaterialTheme.typography.headlineSmall.copy(
            fontSize = 32.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold, color = color,
            textAlign = TextAlign.Center, fontFeatureSettings = "tnum",
        ),
        cursorBrush = SolidColor(color),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        onKeyboardAction = { focus.clearFocus() },
        decorator = { field ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 60.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("¥", fontSize = 22.sp, color = color, fontWeight = FontWeight.Normal)
                Box(Modifier.weight(1f, fill = false).width(IntrinsicSize.Min).widthIn(min = 22.dp)) { field() }
                QingjiIcon(ActionIcon.Edit, size = 16.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}
