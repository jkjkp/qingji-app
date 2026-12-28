package cn.jkp.qingji.ui.designsystem.classic

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.designsystem.tokens.QingjiMotionTokens
import cn.jkp.qingji.ui.designsystem.tokens.QingjiSemanticColors
import cn.jkp.qingji.ui.designsystem.tokens.QingjiShapeTokens
import cn.jkp.qingji.ui.designsystem.tokens.QingjiSurfaceTokens
import cn.jkp.qingji.ui.designsystem.tokens.QingjiThemeSpec
import cn.jkp.qingji.ui.designsystem.tokens.TaskStatusPalette
import cn.jkp.qingji.ui.designsystem.tokens.TileTonePalette
import cn.jkp.qingji.ui.designsystem.tokens.TonePair
import cn.jkp.qingji.ui.theme.QingjiRadius
import cn.jkp.qingji.ui.theme.QingjiTypography

/** Tier 1 Classic 原始色板：仅限本文件映射为语义 Token，禁止跨文件直接引用。 */
private object ClassicPalette {
    val WarmBg = Color(0xFFF7F4EF)
    val Ink = Color(0xFF1F1C1A)
    val MutedLight = Color(0xFF6E6862)
    val HairlineLight = Color(0xFFEDE8E2)
    val AccentLight = Color(0xFF6E4FB8)
    val ErrorLight = Color(0xFFB54545)

    val DarkBg = Color(0xFF1A1A1A)
    val DarkSurface = Color(0xFF242424)
    val DarkInk = Color(0xFFF5F5F5)
    val MutedDark = Color(0xFFA8A8A8)
    val HairlineDark = Color(0xFF333333)
    val AccentDark = Color(0xFFB9A1F7)
    val ErrorDark = Color(0xFFF0A0A0)

    val ExpenseLight = Color(0xFFA8572F)
    val ExpenseDark = Color(0xFFE0A17D)
    val IncomeLight = Color(0xFF3D7249)
    val IncomeDark = Color(0xFF79B98A)
    val DimLight = Color(0xFFADA59D)
    val DimDark = Color(0xFF8A8A8A)

    val LightChips = listOf(
        TonePair(Color(0xFFFBE4C6), Color(0xFF6A4A25)),
        TonePair(Color(0xFFDCEFE3), Color(0xFF33533F)),
        TonePair(Color(0xFFE3F0DC), Color(0xFF37562F)),
        TonePair(Color(0xFFE9E3FA), Color(0xFF4A3C75)),
        TonePair(Color(0xFFF8DFEA), Color(0xFF6E3A52)),
    )
    val DarkChips = listOf(
        TonePair(Color(0xFF4A3625), Color(0xFFFBE4C6)),
        TonePair(Color(0xFF294536), Color(0xFFDCEFE3)),
        TonePair(Color(0xFF30452E), Color(0xFFE3F0DC)),
        TonePair(Color(0xFF3B3459), Color(0xFFE9E3FA)),
        TonePair(Color(0xFF4A2C3C), Color(0xFFF8DFEA)),
    )

    val OverdueLight = TonePair(Color(0xFFFBE3E0), Color(0xFF9C332B))
    val OverdueDark = TonePair(Color(0xFF512B2D), Color(0xFFFFB5AD))
    val DoneDark = TonePair(Color(0xFF294536), Color(0xFFD2EDDC))

    val LightHeat = listOf(
        Color(0xFFF2EFF9), Color(0xFFE1D9FA), Color(0xFFD1C4FB), Color(0xFFC0AFFB), Color(0xFFAF99F9),
        Color(0xFF9F83F6), Color(0xFF906DEF), Color(0xFF8257E9), Color(0xFF7643DF), Color(0xFF6832CE),
    )
    val DarkHeat = listOf(
        Color(0xFF312F37), Color(0xFF423859), Color(0xFF514078), Color(0xFF604997), Color(0xFF7053B4),
        Color(0xFF805FCF), Color(0xFF9271E4), Color(0xFFA585F2), Color(0xFFBA9BFA), Color(0xFFCFB2FF),
    )

    val HeatPopupBg = Color(0xFF29272F)
    val ToastLightBg = Color(0xFF2B2928)
    val ToastDarkBg = Color(0xFF323234)
    val ToastAction = Color(0xFFD9CAFF)
    val ToastLightBorder = Color(0x1FFFFFFF)
    val ToastDarkBorder = Color(0x24FFFFFF)
    val ToastError = Color(0xFFFF8A80)
}

private val ClassicLightScheme = lightColorScheme(
    primary = ClassicPalette.Ink, onPrimary = Color.White,
    background = ClassicPalette.WarmBg, onBackground = ClassicPalette.Ink,
    surface = Color.White, onSurface = ClassicPalette.Ink,
    surfaceVariant = ClassicPalette.WarmBg, onSurfaceVariant = ClassicPalette.MutedLight,
    outline = ClassicPalette.MutedLight, outlineVariant = ClassicPalette.HairlineLight,
    tertiary = ClassicPalette.AccentLight, error = ClassicPalette.ErrorLight,
)

private val ClassicDarkScheme = darkColorScheme(
    primary = ClassicPalette.DarkInk, onPrimary = ClassicPalette.Ink,
    background = ClassicPalette.DarkBg, onBackground = ClassicPalette.DarkInk,
    surface = ClassicPalette.DarkSurface, onSurface = ClassicPalette.DarkInk,
    surfaceVariant = ClassicPalette.DarkBg, onSurfaceVariant = ClassicPalette.MutedDark,
    outline = ClassicPalette.MutedDark, outlineVariant = ClassicPalette.HairlineDark,
    tertiary = ClassicPalette.AccentDark, error = ClassicPalette.ErrorDark,
)

private val ClassicShapes = QingjiShapeTokens(
    cardRadius = 14.dp,
    groupCardRadius = QingjiRadius.Md,
    nestedCardRadius = QingjiRadius.Sm,
    inputRadius = 10.dp,
    buttonRadius = QingjiRadius.Pill,
    chipRadius = QingjiRadius.Pill,
    feedbackRadius = QingjiRadius.Lg,
)

private val ClassicMotion = QingjiMotionTokens(
    snappySpring = false,
    enterDurationMs = 180,
    exitDurationMs = 150,
)

private val ClassicLightSpec = QingjiThemeSpec(
    id = "classic",
    isDark = false,
    colorScheme = ClassicLightScheme,
    typography = QingjiTypography,
    semantic = QingjiSemanticColors(
        expense = ClassicPalette.ExpenseLight,
        income = ClassicPalette.IncomeLight,
        accentSuccess = ClassicPalette.IncomeLight,
        dimText = ClassicPalette.DimLight,
        chipPalette = ClassicPalette.LightChips,
        refundChip = ClassicPalette.LightChips[1],
        tileTones = TileTonePalette(ClassicPalette.LightChips[0], ClassicPalette.LightChips[3]),
        taskStatus = TaskStatusPalette(
            inProgress = ClassicPalette.LightChips[3],
            overdue = ClassicPalette.OverdueLight,
            done = ClassicPalette.LightChips[1],
        ),
        heatmapScale = ClassicPalette.LightHeat,
        heatPopupBg = ClassicPalette.HeatPopupBg,
        heatPopupContent = Color.White,
        feedbackBg = ClassicPalette.ToastLightBg,
        feedbackContent = Color.White,
        feedbackAction = ClassicPalette.ToastAction,
        feedbackBorder = ClassicPalette.ToastLightBorder,
        feedbackError = ClassicPalette.ToastError,
        focusRing = ClassicPalette.HairlineLight,
        nowBadge = TonePair(ClassicPalette.ErrorLight, Color.White),
        nowLine = ClassicPalette.ErrorLight,
        notifyDot = ClassicPalette.ErrorLight,
    ),
    surface = QingjiSurfaceTokens(
        canvasBrush = null,
        cardAlpha = 1f,
        cardBorderWidth = 1.dp,
        cardBorderColor = ClassicPalette.HairlineLight,
        cardElevation = 0.dp,
    ),
    shapes = ClassicShapes,
    motion = ClassicMotion,
)

private val ClassicDarkSpec = QingjiThemeSpec(
    id = "classic",
    isDark = true,
    colorScheme = ClassicDarkScheme,
    typography = QingjiTypography,
    semantic = QingjiSemanticColors(
        expense = ClassicPalette.ExpenseDark,
        income = ClassicPalette.IncomeDark,
        accentSuccess = ClassicPalette.IncomeDark,
        dimText = ClassicPalette.DimDark,
        chipPalette = ClassicPalette.DarkChips,
        refundChip = ClassicPalette.DarkChips[1],
        tileTones = TileTonePalette(ClassicPalette.DarkChips[0], ClassicPalette.DarkChips[3]),
        taskStatus = TaskStatusPalette(
            inProgress = ClassicPalette.DarkChips[3],
            overdue = ClassicPalette.OverdueDark,
            done = ClassicPalette.DoneDark,
        ),
        heatmapScale = ClassicPalette.DarkHeat,
        heatPopupBg = ClassicPalette.HeatPopupBg,
        heatPopupContent = Color.White,
        feedbackBg = ClassicPalette.ToastDarkBg,
        feedbackContent = ClassicPalette.DarkInk,
        feedbackAction = ClassicPalette.ToastAction,
        feedbackBorder = ClassicPalette.ToastDarkBorder,
        feedbackError = ClassicPalette.ToastError,
        focusRing = ClassicPalette.HairlineDark,
        nowBadge = TonePair(ClassicPalette.ErrorDark, ClassicPalette.Ink),
        nowLine = ClassicPalette.ErrorDark,
        notifyDot = ClassicPalette.ErrorDark,
    ),
    surface = QingjiSurfaceTokens(
        canvasBrush = null,
        cardAlpha = 1f,
        cardBorderWidth = 1.dp,
        cardBorderColor = ClassicPalette.HairlineDark,
        cardElevation = 0.dp,
    ),
    shapes = ClassicShapes,
    motion = ClassicMotion,
)

fun classicThemeSpec(darkTheme: Boolean): QingjiThemeSpec =
    if (darkTheme) ClassicDarkSpec else ClassicLightSpec
