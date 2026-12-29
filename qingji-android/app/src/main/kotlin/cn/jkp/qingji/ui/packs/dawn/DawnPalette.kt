package cn.jkp.qingji.ui.packs.dawn

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Brush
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

/** Tier 1 Dawn 原始色板：仅限 ui.packs.dawn 内部使用，供语义 Token 与私有渐变卡映射。 */
internal object DawnPalette {
    val CanvasLightTop = Color(0xFFF5F5F6)
    val CanvasLightMid = Color(0xFFE7E8EB)
    val CanvasLightEnd = Color(0xFFF2F3F5)
    val InkLight = Color(0xFF101316)
    val MutedLight = Color(0xFF5D6168)
    val HairlineLight = Color(0xFFDFE1E6)
    val FrostBorderLight = Color(0xD9FFFFFF)
    val AccentLight = Color(0xFF6B4FD6)
    val ErrorLight = Color(0xFFC23B2B)

    val CanvasDarkTop = Color(0xFF12141A)
    val CanvasDarkMid = Color(0xFF171A22)
    val CanvasDarkEnd = Color(0xFF101217)
    val SurfaceDark = Color(0xFF1E222B)
    val InkDark = Color(0xFFF2F4F7)
    val MutedDark = Color(0xFF9EA4B0)
    val HairlineDark = Color(0xFF2D3340)
    val FrostBorderDark = Color(0x26FFFFFF)
    val AccentDark = Color(0xFFC2A9FF)
    val ErrorDark = Color(0xFFFF9B93)

    val ExpenseLight = Color(0xFFC44D18)
    val ExpenseDark = Color(0xFFFFA578)
    val IncomeLight = Color(0xFF226B46)
    val IncomeDark = Color(0xFF7BE0A4)
    val DimLight = Color(0xFF8C9099)
    val DimDark = Color(0xFF7D8390)

    val KpiGreenLight = listOf(Color(0xFF98D67B), Color(0xFF62C94E), Color(0xFF39AE42))
    val KpiGreenDark = listOf(Color(0xFF2F6E39), Color(0xFF24572D), Color(0xFF1B4423))
    val KpiOrangeLight = listOf(Color(0xFFF0A278), Color(0xFFFF8C3E), Color(0xFFEC6A10))
    val KpiOrangeDark = listOf(Color(0xFF8A4926), Color(0xFF73391B), Color(0xFF5E2B12))

    val NeonLime = Color(0xFFD4F35C)
    val NeonLimeInk = Color(0xFF111419)
    val NeonLimeLineLight = Color(0xFF6FA817)
    val NeonLimeLineDark = Color(0xFFD4F35C)
    val FocusRingLight = Color(0xFFD7CBF4)
    val FocusRingDark = Color(0xFF7B63C6)
    val NotifyDot = Color(0xFFF8468C)

    val LightChips = listOf(
        TonePair(Color(0xFFFBE9E4), Color(0xFFA83520)),
        TonePair(Color(0xFFE3F2EA), Color(0xFF235B44)),
        TonePair(Color(0xFFFBF0D0), Color(0xFF7D540B)),
        TonePair(Color(0xFFECE5FB), Color(0xFF4D3092)),
        TonePair(Color(0xFFE2EBFC), Color(0xFF134CA6)),
    )
    val DarkChips = listOf(
        TonePair(Color(0xFF47251F), Color(0xFFFFB4A3)),
        TonePair(Color(0xFF1E3E31), Color(0xFF9CE3C1)),
        TonePair(Color(0xFF443619), Color(0xFFF4D58D)),
        TonePair(Color(0xFF352857), Color(0xFFD6C4FF)),
        TonePair(Color(0xFF1D3357), Color(0xFFACC9FF)),
    )

    val LightHeat = listOf(
        Color(0xFFECEEF3), Color(0xFFDCEFD8), Color(0xFFC5E6BE), Color(0xFFABDC9F), Color(0xFF8FD181),
        Color(0xFF73C565), Color(0xFF59B84B), Color(0xFF42A43A), Color(0xFF2F8B2B), Color(0xFF1F701E),
    )
    val DarkHeat = listOf(
        Color(0xFF262B36), Color(0xFF243A2C), Color(0xFF284B34), Color(0xFF2D5D3D), Color(0xFF347147),
        Color(0xFF3E8754), Color(0xFF4CA063), Color(0xFF5EB976), Color(0xFF76D08D), Color(0xFF95E5A8),
    )

    val HeatPopupBg = Color(0xFF141820)
    val ToastLightBg = Color(0xFF181C24)
    val ToastDarkBg = Color(0xFF2A303E)
    val ToastLightBorder = Color(0x1FFFFFFF)
    val ToastDarkBorder = Color(0x2EFFFFFF)

    // 底部导航与顶部分段器的两级明度差轨道与单一滑动胶囊色阶。
    // 导航胶囊带 4dp elevation 阴影，轨道色必须是与画布混合后的不透明等效色，否则阴影会从半透明轨道透出压暗整条胶囊。
    val NavTrackLight = Color(0xFFEBEDF0)
    val NavPillLight = Color(0xFFFFFFFF)
    val NavPillBorderLight = Color(0x14000000)
    val NavTrackDark = Color(0xFF13151C)
    val NavPillDark = Color(0xFF282D3B)
    val NavPillBorderDark = Color(0x26FFFFFF)

    val SegTrackLight = Color(0xD6E7E9EE)
    val SegPillLight = Color(0xFFFFFFFF)
    val SegTrackDark = Color(0xFF151820)
    val SegPillDark = Color(0xFF2B3140)
}

private val DawnLightScheme = lightColorScheme(
    primary = DawnPalette.InkLight, onPrimary = Color.White,
    background = DawnPalette.CanvasLightMid, onBackground = DawnPalette.InkLight,
    surface = Color.White, onSurface = DawnPalette.InkLight,
    surfaceVariant = DawnPalette.CanvasLightTop, onSurfaceVariant = DawnPalette.MutedLight,
    outline = DawnPalette.MutedLight, outlineVariant = DawnPalette.HairlineLight,
    tertiary = DawnPalette.AccentLight, error = DawnPalette.ErrorLight,
)

private val DawnDarkScheme = darkColorScheme(
    primary = DawnPalette.InkDark, onPrimary = DawnPalette.InkLight,
    background = DawnPalette.CanvasDarkTop, onBackground = DawnPalette.InkDark,
    surface = DawnPalette.SurfaceDark, onSurface = DawnPalette.InkDark,
    surfaceVariant = DawnPalette.CanvasDarkMid, onSurfaceVariant = DawnPalette.MutedDark,
    outline = DawnPalette.MutedDark, outlineVariant = DawnPalette.HairlineDark,
    tertiary = DawnPalette.AccentDark, error = DawnPalette.ErrorDark,
)

private val DawnShapes = QingjiShapeTokens(
    cardRadius = 22.dp,
    groupCardRadius = 24.dp,
    nestedCardRadius = 16.dp,
    inputRadius = 16.dp,
    buttonRadius = QingjiRadius.Pill,
    chipRadius = QingjiRadius.Pill,
    feedbackRadius = QingjiRadius.Pill,
)

private val DawnMotion = QingjiMotionTokens(
    snappySpring = true,
    enterDurationMs = 190,
    exitDurationMs = 140,
)

/** 等宽数字排版：金额、计数、时刻保持对齐不跳动（对应 DawnUI `.num`）。 */
private val DawnTypography = QingjiTypography.copy(
    titleLarge = QingjiTypography.titleLarge.copy(fontFeatureSettings = "tnum"),
    titleMedium = QingjiTypography.titleMedium.copy(fontFeatureSettings = "tnum"),
    titleSmall = QingjiTypography.titleSmall.copy(fontFeatureSettings = "tnum"),
    bodyLarge = QingjiTypography.bodyLarge.copy(fontFeatureSettings = "tnum"),
    bodyMedium = QingjiTypography.bodyMedium.copy(fontFeatureSettings = "tnum"),
    bodySmall = QingjiTypography.bodySmall.copy(fontFeatureSettings = "tnum"),
    labelLarge = QingjiTypography.labelLarge.copy(fontFeatureSettings = "tnum"),
    labelMedium = QingjiTypography.labelMedium.copy(fontFeatureSettings = "tnum"),
    labelSmall = QingjiTypography.labelSmall.copy(fontFeatureSettings = "tnum"),
)

internal fun dawnThemeSpec(darkTheme: Boolean): QingjiThemeSpec =
    if (darkTheme) DawnDarkSpec else DawnLightSpec

private val DawnLightSpec = QingjiThemeSpec(
    id = DAWN_CLASSIC_UI_PACK_ID,
    isDark = false,
    colorScheme = DawnLightScheme,
    typography = DawnTypography,
    semantic = QingjiSemanticColors(
        expense = DawnPalette.ExpenseLight,
        income = DawnPalette.IncomeLight,
        accentSuccess = DawnPalette.IncomeLight,
        dimText = DawnPalette.DimLight,
        chipPalette = DawnPalette.LightChips,
        refundChip = DawnPalette.LightChips[1],
        tileTones = TileTonePalette(DawnPalette.LightChips[0], DawnPalette.LightChips[3]),
        taskStatus = TaskStatusPalette(
            inProgress = DawnPalette.LightChips[4],
            overdue = DawnPalette.LightChips[0],
            done = DawnPalette.LightChips[1],
        ),
        heatmapScale = DawnPalette.LightHeat,
        heatPopupBg = DawnPalette.HeatPopupBg,
        heatPopupContent = Color.White,
        feedbackBg = DawnPalette.ToastLightBg,
        feedbackContent = Color.White,
        feedbackAction = DawnPalette.NeonLime,
        feedbackBorder = DawnPalette.ToastLightBorder,
        feedbackError = DawnPalette.ErrorDark,
        focusRing = DawnPalette.FocusRingLight,
        nowBadge = TonePair(DawnPalette.NeonLime, DawnPalette.NeonLimeInk),
        nowLine = DawnPalette.NeonLimeLineLight,
        notifyDot = DawnPalette.NotifyDot,
    ),
    surface = QingjiSurfaceTokens(
        canvasBrush = Brush.verticalGradient(
            listOf(DawnPalette.CanvasLightTop, DawnPalette.CanvasLightMid, DawnPalette.CanvasLightEnd),
        ),
        cardAlpha = 0.78f,
        cardBorderWidth = 1.dp,
        cardBorderColor = DawnPalette.FrostBorderLight,
        cardElevation = 0.dp,
    ),
    shapes = DawnShapes,
    motion = DawnMotion,
)

private val DawnDarkSpec = QingjiThemeSpec(
    id = DAWN_CLASSIC_UI_PACK_ID,
    isDark = true,
    colorScheme = DawnDarkScheme,
    typography = DawnTypography,
    semantic = QingjiSemanticColors(
        expense = DawnPalette.ExpenseDark,
        income = DawnPalette.IncomeDark,
        accentSuccess = DawnPalette.IncomeDark,
        dimText = DawnPalette.DimDark,
        chipPalette = DawnPalette.DarkChips,
        refundChip = DawnPalette.DarkChips[1],
        tileTones = TileTonePalette(DawnPalette.DarkChips[0], DawnPalette.DarkChips[3]),
        taskStatus = TaskStatusPalette(
            inProgress = DawnPalette.DarkChips[4],
            overdue = DawnPalette.DarkChips[0],
            done = DawnPalette.DarkChips[1],
        ),
        heatmapScale = DawnPalette.DarkHeat,
        heatPopupBg = DawnPalette.HeatPopupBg,
        heatPopupContent = Color.White,
        feedbackBg = DawnPalette.ToastDarkBg,
        feedbackContent = DawnPalette.InkDark,
        feedbackAction = DawnPalette.NeonLime,
        feedbackBorder = DawnPalette.ToastDarkBorder,
        feedbackError = DawnPalette.ErrorDark,
        focusRing = DawnPalette.FocusRingDark,
        nowBadge = TonePair(DawnPalette.NeonLime, DawnPalette.NeonLimeInk),
        nowLine = DawnPalette.NeonLimeLineDark,
        notifyDot = DawnPalette.NotifyDot,
    ),
    surface = QingjiSurfaceTokens(
        canvasBrush = Brush.verticalGradient(
            listOf(DawnPalette.CanvasDarkTop, DawnPalette.CanvasDarkMid, DawnPalette.CanvasDarkEnd),
        ),
        cardAlpha = 0.88f,
        cardBorderWidth = 1.dp,
        cardBorderColor = DawnPalette.FrostBorderDark,
        cardElevation = 0.dp,
    ),
    shapes = DawnShapes,
    motion = DawnMotion,
)
