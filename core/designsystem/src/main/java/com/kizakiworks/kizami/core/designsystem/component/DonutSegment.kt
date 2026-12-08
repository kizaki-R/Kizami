package com.kizakiworks.kizami.core.designsystem.component

import androidx.compose.ui.graphics.Color

/** [DonutChart] 的一段。[value] 是絕對量(例如美元),比例由圖自己算。 */
data class DonutSegment(val value: Double, val color: Color)
