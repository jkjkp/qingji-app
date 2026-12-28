package cn.jkp.qingji.ui.packs.subscriptions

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

/** Tier 1 Subscriptions（暗夜珊瑚）原始色板：仅限 ui.packs.subscriptions 内部使用。 */
internal object SubsPalette {
    // 暗夜珊瑚深色
    val DarkCanvas = Color(0xFF121212)
    val DarkNav = Color(0xFF181818)
    val DarkPanel = Color(0xFF1A1A1A)
    val DarkPanelAlt = Color(0xFF202020)
    val DarkActiveNav = Color(0xFF262626)
    val DarkSegTrack = Color(0xFF1E1E1E)
    val DarkSegActive = Color(0xFF393939)
    val DarkTooltip = Color(0xFF232323)
    val DarkLine = Color(0xFF262626)
    val DarkHairline = Color(0x18FFFFFF)
    val DarkText = Color(0xFFF2F2F2)
    val DarkMuted = Color(0xFF9A9A9A)
    val DarkDim = Color(0xFF6C6C6C)

    val DarkKpiStart = Color(0xFF212123)
    val DarkKpiEnd = Color(0xFF19191B)
    val DarkSpotlightStart = Color(0xFF553125)
    val DarkSpotlightEnd = Color(0xFF211E1C)

    // 配套高对比冷灰浅色
    val LightCanvas = Color(0xFFF5F6F8)
    val LightNav = Color(0xFFFFFFFF)
    val LightPanel = Color(0xFFFFFFFF)
    val LightPanelAlt = Color(0xFFF0F1F4)
    val LightSegTrack = Color(0xFFECEEF2)
    val LightLine = Color(0xFFE2E4EA)
    val LightText = Color(0xFF15171A)
    val LightMuted = Color(0xFF5E636E)
    val LightDim = Color(0xFF8C919C)
    val LightSpotlightStart = Color(0xFFFFEDE6)
    val LightSpotlightEnd = Color(0xFFFFFFFF)
    val LightKpiStart = Color(0xFFFFFFFF)
    val LightKpiEnd = Color(0xFFF7F8FA)

    // 核心珊瑚红与辅助色
    val Coral = Color(0xFFFF5A36)
    val CoralLightInk = Color(0xFFD9411E)
    val Green = Color(0xFF2FD36B)
    val GreenLightInk = Color(0xFF1A7F42)
    val Blue = Color(0xFF3B8CFF)
    val BlueLightInk = Color(0xFF1C62C9)

    val DarkChips = listOf(
        TonePair(Color(0xFF3A221C), Color(0xFFFF886B)), // coral
        TonePair(Color(0xFF193524), Color(0xFF5CE08C)), // green
        TonePair(Color(0xFF1B2B45), Color(0xFF7CB4FF)), // blue
        TonePair(Color(0xFF3B2E18), Color(0xFFFFC15E)), // amber
        TonePair(Color(0xFF2D2542), Color(0xFFCBB9FF)), // violet
    )
    val LightChips = listOf(
        TonePair(Color(0xFFFFECE6), Color(0xFFB53316)),
        TonePair(Color(0xFFE3F7EA), Color(0xFF176B37)),
        TonePair(Color(0xFFE5F0FF), Color(0xFF1652AD)),
        TonePair(Color(0xFFFFF3DD), Color(0xFF8A5306)),
        TonePair(Color(0xFFF0EBFF), Color(0xFF5235A3)),
    )

    val DarkHeat = listOf(
        Color(0xFF222224), Color(0xFF35211C), Color(0xFF47271F), Color(0xFF5D2E23), Color(0xFF753626),
        Color(0xFF913E29), Color(0xFFAE462C), Color(0xFFCB4E2F), Color(0xFFE65433), Color(0xFFFF5A36),
    )
    val LightHeat = listOf(
        Color(0xFFECEEF2), Color(0xFFFFE6DE), Color(0xFFFFD3C4), Color(0xFFFFBEA8), Color(0xFFFFA78B),
        Color(0xFFFF8F6E), Color(0xFFFF7A54), Color(0xFFF2633D), Color(0xFFD94A26), Color(0xFFB83615),
    )

    val ToastLightBg = Color(0xFF1D1E22)
    val ToastDarkBg = Color(0xFF2B2B2E)
    val ToastAction = Color(0xFFFF6E4D)
    val ToastLightBorder = Color(0x1FFFFFFF)
    val ToastDarkBorder = Color(0x24FFFFFF)
}

private val SubsDarkScheme = darkColorScheme(
    primary = SubsPalette.Coral, onPrimary = Color.White,
    background = SubsPalette.DarkCanvas, onBackground = SubsPalette.DarkText,
    surface = SubsPalette.DarkPanel, onSurface = SubsPalette.DarkText,
    surfaceVariant = SubsPalette.DarkPanelAlt, onSurfaceVariant = SubsPalette.DarkMuted,
    outline = SubsPalette.DarkMuted, outlineVariant = SubsPalette.DarkLine,
    tertiary = SubsPalette.Blue, error = SubsPalette.Coral,
)

private val SubsLightScheme = lightColorScheme(
    primary = SubsPalette.CoralLightInk, onPrimary = Color.White,
    background = SubsPalette.LightCanvas, onBackground = SubsPalette.LightText,
    surface = SubsPalette.LightPanel, onSurface = SubsPalette.LightText,
    surfaceVariant = SubsPalette.LightPanelAlt, onSurfaceVariant = SubsPalette.LightMuted,
    outline = SubsPalette.LightMuted, outlineVariant = SubsPalette.LightLine,
    tertiary = SubsPalette.BlueLightInk, error = SubsPalette.CoralLightInk,
)

private val SubsShapes = QingjiShapeTokens(
    cardRadius = 18.dp,
    groupCardRadius = 18.dp,
    nestedCardRadius = 12.dp,
    inputRadius = QingjiRadius.Pill,
    buttonRadius = QingjiRadius.Pill,
    chipRadius = QingjiRadius.Pill,
    feedbackRadius = 14.dp,
)

private val SubsMotion = QingjiMotionTokens(
    snappySpring = true,
    enterDurationMs = 170,
    exitDurationMs = 130,
)

private val SubsTypography = QingjiTypography.copy(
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

internal fun subsThemeSpec(darkTheme: Boolean): QingjiThemeSpec =
    if (darkTheme) SubsDarkSpec else SubsLightSpec

private val SubsDarkSpec = QingjiThemeSpec(
    id = SUBS_CLASSIC_UI_PACK_ID,
    isDark = true,
    colorScheme = SubsDarkScheme,
    typography = SubsTypography,
    semantic = QingjiSemanticColors(
        expense = SubsPalette.Coral,
        income = SubsPalette.Green,
        accentSuccess = SubsPalette.Green,
        dimText = SubsPalette.DarkDim,
        chipPalette = SubsPalette.DarkChips,
        refundChip = SubsPalette.DarkChips[1],
        tileTones = TileTonePalette(SubsPalette.DarkChips[0], SubsPalette.DarkChips[2]),
        taskStatus = TaskStatusPalette(
            inProgress = SubsPalette.DarkChips[2],
            overdue = SubsPalette.DarkChips[0],
            done = SubsPalette.DarkChips[1],
        ),
        heatmapScale = SubsPalette.DarkHeat,
        heatPopupBg = SubsPalette.DarkTooltip,
        heatPopupContent = SubsPalette.DarkText,
        feedbackBg = SubsPalette.ToastDarkBg,
        feedbackContent = SubsPalette.DarkText,
        feedbackAction = SubsPalette.ToastAction,
        feedbackBorder = SubsPalette.ToastDarkBorder,
        feedbackError = SubsPalette.ToastAction,
        focusRing = SubsPalette.Coral,
        nowBadge = TonePair(SubsPalette.Coral, Color.White),
        nowLine = SubsPalette.Coral,
        notifyDot = SubsPalette.Coral,
    ),
    surface = QingjiSurfaceTokens(
        canvasBrush = null,
        cardAlpha = 1f,
        cardBorderWidth = 1.dp,
        cardBorderColor = SubsPalette.DarkHairline,
        cardElevation = 0.dp,
    ),
    shapes = SubsShapes,
    motion = SubsMotion,
)

private val SubsLightSpec = QingjiThemeSpec(
    id = SUBS_CLASSIC_UI_PACK_ID,
    isDark = false,
    colorScheme = SubsLightScheme,
    typography = SubsTypography,
    semantic = QingjiSemanticColors(
        expense = SubsPalette.CoralLightInk,
        income = SubsPalette.GreenLightInk,
        accentSuccess = SubsPalette.GreenLightInk,
        dimText = SubsPalette.LightDim,
        chipPalette = SubsPalette.LightChips,
        refundChip = SubsPalette.LightChips[1],
        tileTones = TileTonePalette(SubsPalette.LightChips[0], SubsPalette.LightChips[2]),
        taskStatus = TaskStatusPalette(
            inProgress = SubsPalette.LightChips[2],
            overdue = SubsPalette.LightChips[0],
            done = SubsPalette.LightChips[1],
        ),
        heatmapScale = SubsPalette.LightHeat,
        heatPopupBg = SubsPalette.DarkTooltip,
        heatPopupContent = SubsPalette.DarkText,
        feedbackBg = SubsPalette.ToastLightBg,
        feedbackContent = SubsPalette.DarkText,
        feedbackAction = SubsPalette.ToastAction,
        feedbackBorder = SubsPalette.ToastLightBorder,
        feedbackError = SubsPalette.ToastAction,
        focusRing = SubsPalette.CoralLightInk,
        nowBadge = TonePair(SubsPalette.CoralLightInk, Color.White),
        nowLine = SubsPalette.CoralLightInk,
        notifyDot = SubsPalette.CoralLightInk,
    ),
    surface = QingjiSurfaceTokens(
        canvasBrush = Brush.verticalGradient(listOf(SubsPalette.LightCanvas, SubsPalette.LightPanelAlt)),
        cardAlpha = 1f,
        cardBorderWidth = 1.dp,
        cardBorderColor = SubsPalette.LightLine,
        cardElevation = 0.dp,
    ),
    shapes = SubsShapes,
    motion = SubsMotion,
)
