package com.kizakiworks.kizami.core.designsystem.theme

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

val LocalGaugeColors: ProvidableCompositionLocal<GaugeColors> =
    staticCompositionLocalOf { gaugeColors(amoled = false) }

val LocalGaugeTypography: ProvidableCompositionLocal<GaugeTypography> =
    staticCompositionLocalOf { gaugeTypography }

object GaugeTheme {
    val colors: GaugeColors
        @Composable @ReadOnlyComposable
        get() = LocalGaugeColors.current

    val typography: GaugeTypography
        @Composable @ReadOnlyComposable
        get() = LocalGaugeTypography.current
}

/**
 * 這個 app 只有深色。不是偷懶——儀表板的重點是讓數字在暗背景上發亮,
 * 淺色版會逼著整套層次與玻璃配方重做一遍。
 */
@Composable
fun GaugeTheme(
    amoled: Boolean = false,
    content: @Composable () -> Unit
) {
    val colors = gaugeColors(amoled)

    val material = darkColorScheme(
        primary = colors.accent,
        onPrimary = colors.bgBase,
        secondary = colors.accentMuted,
        background = colors.bgBase,
        onBackground = colors.textPrimary,
        surface = colors.bgElevated,
        onSurface = colors.textPrimary,
        surfaceVariant = colors.bgElevated,
        onSurfaceVariant = colors.textSecondary,
        outline = colors.divider,
        error = colors.critical,
        onError = colors.textPrimary
    )

    CompositionLocalProvider(
        LocalGaugeColors provides colors,
        LocalGaugeTypography provides gaugeTypography,
        LocalTextSelectionColors provides TextSelectionColors(
            handleColor = colors.accent,
            backgroundColor = colors.accent.copy(alpha = 0.28f)
        )
    ) {
        MaterialTheme(
            colorScheme = material,
            typography = materialTypography(),
            content = content
        )
    }
}

/** Material 元件(Switch、Slider…)也吃 Manrope,避免混字型。 */
private fun materialTypography(): Typography {
    val t = gaugeTypography
    return Typography(
        displayLarge = t.display,
        headlineSmall = t.metric,
        titleMedium = t.title,
        bodyLarge = t.body,
        bodyMedium = t.body,
        labelLarge = t.bodyMedium,
        labelMedium = t.caption,
        labelSmall = t.micro
    )
}
