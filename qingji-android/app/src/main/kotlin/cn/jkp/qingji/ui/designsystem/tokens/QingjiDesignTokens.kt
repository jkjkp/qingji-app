package cn.jkp.qingji.ui.designsystem.tokens

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

/** 成对的容器底色与前景色，用于芯片、状态徽章与入口方块。 */
@Immutable
data class TonePair(
    val container: Color,
    val content: Color,
)

@Immutable
data class TaskStatusPalette(
    val inProgress: TonePair,
    val overdue: TonePair,
    val done: TonePair,
)

@Immutable
data class TileTonePalette(
    val peach: TonePair,
    val lavender: TonePair,
)

/**
 * Tier 2 语义色契约：业务与组件只消费此处语义角色，不直接引用原始十六进制色。
 */
@Immutable
data class QingjiSemanticColors(
    val expense: Color,
    val income: Color,
    val accentSuccess: Color,
    val dimText: Color,
    val chipPalette: List<TonePair>,
    val refundChip: TonePair,
    val tileTones: TileTonePalette,
    val taskStatus: TaskStatusPalette,
    val heatmapScale: List<Color>,
    val heatPopupBg: Color,
    val heatPopupContent: Color,
    val feedbackBg: Color,
    val feedbackContent: Color,
    val feedbackAction: Color,
    val feedbackBorder: Color,
    val feedbackError: Color,
    val focusRing: Color,
    val nowBadge: TonePair,
    val nowLine: Color,
    val notifyDot: Color,
)

/** Tier 3 容器表面材质参数：区分实底细描边与半透明磨砂等风格。 */
@Immutable
data class QingjiSurfaceTokens(
    val canvasBrush: Brush?,
    /** 卡片底色不透明度；小于 1 时是半透明磨砂底，同形 Surface 不得再设 shadowElevation，否则阴影会透出。 */
    val cardAlpha: Float,
    val cardBorderWidth: Dp,
    val cardBorderColor: Color,
    val cardElevation: Dp,
)

/** Tier 3 形状圆角阶梯。 */
@Immutable
data class QingjiShapeTokens(
    val cardRadius: Dp,
    val groupCardRadius: Dp,
    val nestedCardRadius: Dp,
    val inputRadius: Dp,
    val buttonRadius: Dp,
    val chipRadius: Dp,
    val feedbackRadius: Dp,
)

/** Tier 3 动效节奏参数。 */
@Immutable
data class QingjiMotionTokens(
    val snappySpring: Boolean,
    val enterDurationMs: Int,
    val exitDurationMs: Int,
)

/** 一套完整界面风格的主题规格，与浅/深色模式正交。 */
@Immutable
data class QingjiThemeSpec(
    val id: String,
    val isDark: Boolean,
    val colorScheme: ColorScheme,
    val typography: Typography,
    val semantic: QingjiSemanticColors,
    val surface: QingjiSurfaceTokens,
    val shapes: QingjiShapeTokens,
    val motion: QingjiMotionTokens,
)
