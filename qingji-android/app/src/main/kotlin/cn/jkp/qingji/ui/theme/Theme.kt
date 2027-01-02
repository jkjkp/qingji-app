package cn.jkp.qingji.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import cn.jkp.qingji.ui.designsystem.classic.classicThemeSpec
import cn.jkp.qingji.ui.designsystem.locals.LocalQingjiColors
import cn.jkp.qingji.ui.designsystem.locals.LocalQingjiComponentOverrides
import cn.jkp.qingji.ui.designsystem.locals.LocalQingjiDark
import cn.jkp.qingji.ui.designsystem.locals.LocalQingjiMotion
import cn.jkp.qingji.ui.designsystem.locals.LocalQingjiShapes
import cn.jkp.qingji.ui.designsystem.locals.LocalQingjiSurface
import cn.jkp.qingji.ui.designsystem.locals.LocalQingjiThemeProvided
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.designsystem.primitives.DefaultUiComponentOverrides
import cn.jkp.qingji.ui.designsystem.primitives.UiComponentOverrides
import cn.jkp.qingji.ui.designsystem.tokens.ChartPalette
import cn.jkp.qingji.ui.designsystem.tokens.QingjiThemeSpec

@Composable
fun QingjiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    spec: QingjiThemeSpec = classicThemeSpec(darkTheme),
    overrides: UiComponentOverrides = DefaultUiComponentOverrides,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalQingjiColors provides spec.semantic,
        LocalQingjiSurface provides spec.surface,
        LocalQingjiDark provides spec.isDark,
        LocalQingjiThemeProvided provides true,
        LocalQingjiShapes provides spec.shapes,
        LocalQingjiMotion provides spec.motion,
        LocalQingjiComponentOverrides provides overrides,
    ) {
        MaterialTheme(
            colorScheme = spec.colorScheme,
            typography = spec.typography,
        ) {
            CompositionLocalProvider(LocalContentColor provides spec.colorScheme.onBackground, content = content)
        }
    }
}

/**
 * The app can force light or dark independently of the system setting, so `isSystemInDarkTheme()`
 * is not a reliable signal inside the UI. Ask the active theme or colour scheme instead.
 */
@Composable
fun isDarkScheme(): Boolean =
    if (LocalQingjiThemeProvided.current) QingjiDesign.isDark
    else MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable
internal fun chartPalette(): ChartPalette = if (isDarkScheme()) ChartPalette.Dark else ChartPalette.Light

/** Non-chart ledger amounts use the active design system's semantic tokens. */
@Composable
fun expenseColor(): Color = QingjiDesign.colors.expense

@Composable
fun incomeColor(): Color = QingjiDesign.colors.income
