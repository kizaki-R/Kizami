package com.kizakiworks.kizami.core.designsystem.theme

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.FontVariationAxis
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Manrope 可變字型,用 variation 開出 500/600/700/800 四個字重。
 * 只帶一個檔而不是四個靜態檔:字重軸在同一份字形資料裡,APK 比較小。
 * 中文走系統字型 fallback,不另外帶。
 *
 * **為什麼不用 `Font(resId = R.font.manrope, variationSettings = ...)`**:
 * 那條路徑是 ResourcesCompat.getFont 先載入、再用 Paint.setFontVariationSettings 事後「改裝」,
 * 實機(Android 16 / MIUI)上看到拉丁字全部停在字型預設實例 wght=200(最細),
 * 而字型檔本身是對的、字重對應也對,所以「事後改裝」是唯一剩下會丟掉 variation 的地方——
 * ⚠ 這是推論,沒有在實機上直接證實過。
 * 改走 assets + Typeface.Builder.setFontVariationSettings:variation 在建立 Typeface 的當下
 * 就交給 framework,不再經過那一步。字型檔因此放在 assets/fonts/ 而非 res/font/。
 * 若新版裝上去字重仍是最細,這個推論就是錯的,要重新查。
 */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val ManropeFamily = FontFamily(
    ManropeFont(FontWeight.Medium, 500),
    ManropeFont(FontWeight.SemiBold, 600),
    ManropeFont(FontWeight.Bold, 700),
    ManropeFont(FontWeight.ExtraBold, 800)
)

private const val MANROPE_ASSET = "fonts/manrope.ttf"

/**
 * 以 Context 的 AssetManager 直接建 Typeface。loader 是單例,字型的 equals 只看字重,
 * 這樣 Compose 的 typeface 快取才會命中,不會每次重組都重新建一份。
 */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private class ManropeFont(override val weight: FontWeight, private val wght: Int) :
    AndroidFont(
        FontLoadingStrategy.Blocking,
        ManropeLoader,
        FontVariation.Settings(FontVariation.weight(wght))
    ) {
    override val style: FontStyle = FontStyle.Normal

    override fun equals(other: Any?) = other is ManropeFont && other.wght == wght

    override fun hashCode() = wght
}

private object ManropeLoader : AndroidFont.TypefaceLoader {
    override fun loadBlocking(context: Context, font: AndroidFont): Typeface? {
        val axes = arrayOf(FontVariationAxis("wght", (font as ManropeFont).wghtValue().toFloat()))
        return Typeface.Builder(context.assets, MANROPE_ASSET)
            .setFontVariationSettings(axes)
            .build()
    }

    // 字型在 APK 裡,沒有非同步載入這回事;Blocking 策略下 Compose 不會呼叫這個
    override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface? =
        loadBlocking(context, font)
}

private fun ManropeFont.wghtValue(): Int = weight.weight

/**
 * `tnum` = tabular figures。倒數計時每分鐘跳一次,如果數字寬度會變,
 * 整行字就會左右抖——這是質感崩掉最快的一種方式。
 */
private const val TABULAR = "tnum"

private val TightLineHeight = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None
)

@Immutable
data class GaugeTypography(
    /** 詳情頁大環中間的數字。 */
    val hero: TextStyle,
    val display: TextStyle,
    val metric: TextStyle,
    val metricSmall: TextStyle,
    /**
     * 分頁大標(設定 / 花費…)。跟 display 同一種語氣(粗體 + 負字距),
     * 但收成較小的尺寸。獨立成一個 token 是因為各畫面原本各自寫
     * `display.copy(fontSize = metric.fontSize)`——那樣會連 48sp 的行高一起帶過去,
     * 標題上下就多出一截莫名其妙的空白,而且改一次要改好幾個檔案。
     */
    val screenTitle: TextStyle,
    val title: TextStyle,
    val body: TextStyle,
    val bodyMedium: TextStyle,
    val caption: TextStyle,
    val micro: TextStyle
)

private fun base(
    size: Int,
    weight: FontWeight,
    lineHeight: Int,
    letterSpacing: Double = 0.0,
    tabular: Boolean = false
) = TextStyle(
    fontFamily = ManropeFamily,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing.em,
    fontFeatureSettings = if (tabular) TABULAR else null,
    lineHeightStyle = TightLineHeight,
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)

val gaugeTypography = GaugeTypography(
    hero = base(52, FontWeight.ExtraBold, 54, -0.04, tabular = true),
    display = base(44, FontWeight.ExtraBold, 48, -0.035, tabular = true),
    metric = base(32, FontWeight.ExtraBold, 34, -0.03, tabular = true),
    metricSmall = base(18, FontWeight.ExtraBold, 22, 0.0, tabular = true),
    screenTitle = base(30, FontWeight.ExtraBold, 36, -0.02),
    title = base(18, FontWeight.ExtraBold, 24, -0.01),
    body = base(15, FontWeight.SemiBold, 21),
    bodyMedium = base(15, FontWeight.ExtraBold, 21),
    caption = base(12, FontWeight.Bold, 16),
    micro = base(11, FontWeight.SemiBold, 15, 0.0, tabular = true)
)
