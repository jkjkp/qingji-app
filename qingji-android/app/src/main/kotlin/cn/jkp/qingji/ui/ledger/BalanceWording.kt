package cn.jkp.qingji.ui.ledger

import cn.jkp.qingji.domain.ledger.displayMoney

/**
 * 结余 = 收入 − 支出，符号自己说明方向：正数是这个月剩下的，负数是花超的。
 *
 * 之前这一栏叫「净支出」、符号取反，负值时还得改名成「结余」，同一笔数出现两个名字（用户
 * 2026-12-10 指出三个指标字面有歧义）。现在账单页第三栏和统计页读数共用「结余 + 带符号金额」，
 * 名字只出现一次，方向交给正负号。
 */
internal fun balanceText(value: Long): String = when {
    value > 0 -> "+¥${displayMoney(value)}"
    value < 0 -> "−¥${displayMoney(-value)}"
    else -> "¥${displayMoney(0)}"
}
