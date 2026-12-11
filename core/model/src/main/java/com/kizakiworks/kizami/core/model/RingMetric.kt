package com.kizakiworks.kizami.core.model

/**
 * 儀表板最上方同心圓畫哪個窗口。
 *
 * 存進 DataStore 的是 [name],列舉名稱一旦發出去就不能改。
 * 放在 core:model 是因為 [ProviderUsageView] 要用它挑窗口,而 model 不能依賴 DataStore。
 */
enum class RingMetric {
    /** 5 小時窗口:「我現在還能不能用」。剛重置時整圈幾乎是空的。 */
    FIVE_HOUR,

    /** 每週:較穩定,也是 Grok 這種只有週限額的家唯一有的窗口。 */
    WEEKLY,

    /** 兩者取已用較高的那個:最接近上限的瓶頸。圖例要標出是哪個窗口。 */
    HIGHEST;

    companion object {
        fun fromStored(raw: String?): RingMetric = entries.firstOrNull { it.name == raw } ?: HIGHEST
    }
}
