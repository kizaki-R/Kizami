package com.kizakiworks.kizami.core.model

/**
 * 橫向桌面小工具的樣式,每種樣式是桌面上一個獨立的小工具(使用者可以同時擺好幾個)。
 * 兩列版兩種都有;一列版只有圓環,清單放不下一家一行,所以清單小工具縮成一列時也畫圓環。
 */
enum class WidgetStyle {
    /** 圓環:一列單環、兩列同心雙環。 */
    RING,

    /** 清單:一家一行,5H 與週並排。 */
    LIST
}
