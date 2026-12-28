package cn.jkp.qingji.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 全站 4dp 网格尺寸与圆角 Token，作为页边距、顶栏高度、卡片内边距和块间距的唯一来源。
 */
object QingjiSpacing {
    /** 一级/二级页面统一左右页边距。 */
    val PageHorizontal = 16.dp
    /** 顶栏统一高度。 */
    val TopBarHeight = 56.dp
    /** 卡片标准内边距。 */
    val CardPadding = 16.dp
    /** 紧凑行式卡片纵向内边距。 */
    val CompactRowVertical = 12.dp
    /** 极小间距：标题与副标题等紧密关联元素。 */
    val GapXs = 4.dp
    /** 组内小间距：分节头到首张卡、同轮问答。 */
    val GapSm = 8.dp
    /** 同级卡片间距：卡片间纵横等距网格。 */
    val GapMd = 12.dp
    /** 区块/分节大间距：不同功能区、跨回合。 */
    val GapLg = 20.dp
    /** 列表底部基础留白。 */
    val ListBottom = 24.dp
}

object QingjiRadius {
    val Sm = 12.dp
    val Md = 16.dp
    val Lg = 24.dp
    val Pill = 999.dp
}

/**
 * 统一系统 sans 字阶与 1.4–1.6x 行高，避免各页零散硬编码字号和行距。
 */
val QingjiTypography = Typography(
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
)

// 默认顶栏样式。独立于弹窗、金额和正文，跟随系统字体缩放。
val Typography.barTitle: TextStyle
    get() = titleLarge.copy(fontSize = 20.sp, lineHeight = 28.sp, letterSpacing = 0.sp)

val Typography.barAction: TextStyle
    get() = barTitle.copy(fontWeight = FontWeight.Medium)

val Typography.compactBarTitle: TextStyle
    get() = barTitle.copy(fontSize = 18.sp)

// 只派生字重，保留每个角色原有的字号、行高与字距。
internal val Typography.sectionTitle: TextStyle
    get() = titleSmall.copy(fontWeight = FontWeight.Medium)

internal val Typography.metadata: TextStyle
    get() = labelMedium.copy(fontWeight = FontWeight.Normal)

internal val Typography.smallMetadata: TextStyle
    get() = labelSmall.copy(fontWeight = FontWeight.Normal)

internal val Typography.amountRow: TextStyle
    get() = bodyLarge.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")

/** 账单三栏汇总金额：16sp SemiBold，等宽数字；符号缩放见 QingjiAmount。 */
internal val Typography.amountSummary: TextStyle
    get() = titleMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")

/** 统计页概览金额：20sp SemiBold，等宽数字。 */
internal val Typography.amountOverview: TextStyle
    get() = barTitle.copy(fontFeatureSettings = "tnum")

internal fun Typography.calendarDate(today: Boolean): TextStyle =
    if (today) titleSmall else titleSmall.copy(fontWeight = FontWeight.Normal)

// 文字按钮与弹窗沿用组件下发的文本样式，避免替换字号或行高。
internal val SecondaryActionWeight = FontWeight.Normal
internal val DialogTitleWeight = FontWeight.Medium
