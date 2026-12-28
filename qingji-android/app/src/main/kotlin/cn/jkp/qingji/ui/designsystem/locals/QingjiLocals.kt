package cn.jkp.qingji.ui.designsystem.locals

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import cn.jkp.qingji.ui.designsystem.classic.classicThemeSpec
import cn.jkp.qingji.ui.designsystem.primitives.DefaultUiComponentOverrides
import cn.jkp.qingji.ui.designsystem.primitives.UiComponentOverrides
import cn.jkp.qingji.ui.designsystem.tokens.QingjiMotionTokens
import cn.jkp.qingji.ui.designsystem.tokens.QingjiSemanticColors
import cn.jkp.qingji.ui.designsystem.tokens.QingjiShapeTokens
import cn.jkp.qingji.ui.designsystem.tokens.QingjiSurfaceTokens

private val DefaultSpec = classicThemeSpec(darkTheme = false)

// 按变化频率拆分：色彩与表面在明暗切换时更新；形状、动效与组件覆写只在切换风格时更新。
val LocalQingjiColors = compositionLocalOf<QingjiSemanticColors> { DefaultSpec.semantic }
val LocalQingjiSurface = compositionLocalOf<QingjiSurfaceTokens> { DefaultSpec.surface }
val LocalQingjiDark = compositionLocalOf { false }
val LocalQingjiThemeProvided = staticCompositionLocalOf { false }
val LocalQingjiShapes = staticCompositionLocalOf<QingjiShapeTokens> { DefaultSpec.shapes }
val LocalQingjiMotion = staticCompositionLocalOf<QingjiMotionTokens> { DefaultSpec.motion }
val LocalQingjiComponentOverrides = staticCompositionLocalOf<UiComponentOverrides> { DefaultUiComponentOverrides }

/** 设计系统统一只读访问入口，避免各业务页面直接接触底层 Local。 */
object QingjiDesign {
    val colors: QingjiSemanticColors
        @Composable @ReadOnlyComposable get() = LocalQingjiColors.current

    val surface: QingjiSurfaceTokens
        @Composable @ReadOnlyComposable get() = LocalQingjiSurface.current

    val shapes: QingjiShapeTokens
        @Composable @ReadOnlyComposable get() = LocalQingjiShapes.current

    val motion: QingjiMotionTokens
        @Composable @ReadOnlyComposable get() = LocalQingjiMotion.current

    val isDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalQingjiDark.current

    val components: UiComponentOverrides
        @Composable @ReadOnlyComposable get() = LocalQingjiComponentOverrides.current
}
