package com.kizakiworks.kizami.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * 「液態玻璃」色票。只有深色,而且推翻了早期的
 * 「同屏只有一個 accent」:環與條吃各家品牌色,accent 本身就是白。
 */
@Immutable
data class GaugeColors(
    val bgBase: Color,
    val bgElevated: Color,
    val bgSunken: Color,
    val glass: Color,
    val glassPressed: Color,
    val strokeTop: Color,
    val strokeBottom: Color,
    /** 靜態玻璃卡的填色。內容卡不模糊,半透明填色就足夠。 */
    val card: Color,
    val cardStroke: Color,
    /** 卡片頂部內側的高光線。 */
    val cardHighlight: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val divider: Color,
    val accent: Color,
    val accentMuted: Color,
    /** 白底按鈕(accent)上的字。 */
    val onAccent: Color,
    val ok: Color,
    val warn: Color,
    val critical: Color,
    val track: Color
) {
    /**
     * 環、條的顏色 = 該家品牌色;超過 85% 才覆蓋成 critical。
     * 品牌色不能把危險蓋掉,但也不要在 60–85% 就把整條環染黃——黃色只出現在數字上([percentColor])。
     */
    fun levelColor(utilizationPct: Float?, brand: Color): Color =
        if (utilizationPct != null && utilizationPct > 85f) critical else brand

    /** 百分比「數字」的顏色:> 85% critical、≥ 60% warn、其餘白。 */
    fun percentColor(utilizationPct: Float?): Color = when {
        utilizationPct == null -> textPrimary
        utilizationPct > 85f -> critical
        utilizationPct >= 60f -> warn
        else -> textPrimary
    }

    /** 狀態燈點:這裡才用綠色。 */
    fun dot(utilizationPct: Float?): Color = when {
        utilizationPct == null -> textTertiary
        utilizationPct > 85f -> critical
        utilizationPct >= 60f -> warn
        else -> ok
    }
}

/** `OBSIDIAN` = 環境光開:#07080C 底 + 品牌色光暈。 */
private val Obsidian = GaugeColors(
    bgBase = Color(0xFF07080C),
    bgElevated = Color(0xFF15171D),
    bgSunken = Color(0xFF000000),
    glass = Color.White.copy(alpha = 0.10f),
    glassPressed = Color.White.copy(alpha = 0.16f),
    strokeTop = Color.White.copy(alpha = 0.22f),
    strokeBottom = Color.White.copy(alpha = 0.06f),
    card = Color.White.copy(alpha = 0.08f),
    cardStroke = Color.White.copy(alpha = 0.14f),
    cardHighlight = Color.White.copy(alpha = 0.20f),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color.White.copy(alpha = 0.80f),
    // 最淡的字。不要再更淡:底下有彩色光暈時 60% 以下會掉到 4.5:1 以下
    textTertiary = Color.White.copy(alpha = 0.68f),
    divider = Color.White.copy(alpha = 0.10f),
    accent = Color(0xFFFFFFFF),
    accentMuted = Color.White.copy(alpha = 0.45f),
    onAccent = Color(0xFF07080C),
    ok = Color(0xFF6FE3A6),
    warn = Color(0xFFFFD27A),
    critical = Color(0xFFFF7A70),
    track = Color.White.copy(alpha = 0.12f)
)

/** `MIDNIGHT` = 環境光關:只把底層換成純黑,其餘不動。 */
private val Midnight = Obsidian.copy(bgBase = Color(0xFF000000))

/** 參數名沿用 amoled:true = 純黑(環境光關)。ThemeMode 的列舉名稱不能改。 */
internal fun gaugeColors(amoled: Boolean): GaugeColors = if (amoled) Midnight else Obsidian
