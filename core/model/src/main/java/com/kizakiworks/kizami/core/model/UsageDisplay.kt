package com.kizakiworks.kizami.core.model

import kotlin.math.roundToInt

/**
 * 「顯示邏輯」:主數字顯示已用,還是剩餘。
 *
 * 放在 core:model 而不是 datastore,是因為 designsystem / widget 也要認得它,
 * 而它們不能(也不該)依賴 DataStore。存進 DataStore 的是 [name],列舉名稱一旦發出去就不能改。
 */
enum class UsageDisplay {
    /** 主數字 = 已用 %(1.0 之前的唯一行為,所以是預設)。 */
    USED,

    /** 主數字 = 剩餘 %;小字改講已用。 */
    REMAINING;

    companion object {
        /** 讀取已存的值。沒存過、被未來版本寫入的陌生字串、備份檔裡的亂值,一律退回 [USED]——不丟例外。 */
        fun fromStored(raw: String?): UsageDisplay = entries.firstOrNull { it.name == raw } ?: USED
    }
}

/**
 * 「已用 / 剩餘」的唯一換算處。**所有畫面都走這裡**,不要在畫面裡自己 `100 - x`:
 * 各處各算一次,四捨五入的方向只要有一處不同,同一個數字在兩個畫面就會差 1,
 * 而且「已用 + 剩餘 ≠ 100」會讓人懷疑 app 算錯。
 *
 * 規則:先把已用值夾到 0..100 再四捨五入成整數,剩餘 = 100 - 那個整數。
 * 這樣畫面上的已用與剩餘加起來永遠剛好是 100(例:57.4 → 已用 57 / 剩 43)。
 * 沒有數字(null、NaN)一律回 null,畫面顯示「—」——不能因為「剩餘 = 100 - 沒有」就秀出 100%。
 */
object UsagePercent {

    /** 已用的整數百分比,0..100;未知為 null。 */
    fun used(usedPct: Float?): Int? {
        if (usedPct == null || usedPct.isNaN()) return null
        return usedPct.coerceIn(0f, 100f).roundToInt()
    }

    /** 剩餘的整數百分比,0..100;未知為 null。 */
    fun left(usedPct: Float?): Int? = used(usedPct)?.let { 100 - it }

    /** 主數字。 */
    fun big(usedPct: Float?, mode: UsageDisplay): Int? =
        if (mode == UsageDisplay.USED) used(usedPct) else left(usedPct)

    /** 小字:主數字的另一面。 */
    fun small(usedPct: Float?, mode: UsageDisplay): Int? =
        if (mode == UsageDisplay.USED) left(usedPct) else used(usedPct)

    /**
     * 環 / 條要畫多長(0..100,連續值,不取整,動畫才平順)。跟著主數字走:
     * REMAINING 時 = 剩餘,所以幾乎滿的額度會是幾乎滿的環。
     * **顏色不從這裡來**——顏色一律看已用值,見 `GaugeColors.levelColor`。
     */
    fun arc(usedPct: Float?, mode: UsageDisplay): Float? {
        if (usedPct == null || usedPct.isNaN()) return null
        val used = usedPct.coerceIn(0f, 100f)
        return if (mode == UsageDisplay.USED) used else 100f - used
    }
}
