package com.kizakiworks.kizami.core.designsystem.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * 手繪線性圖示。刻意不引 material-icons-extended:
 * 那套是填色風格,跟這個 app 的 1.5dp 線稿語彙不搭,而且會塞幾千個用不到的向量進 APK。
 */
private fun lineIcon(name: String, pathData: String, strokeWidth: Float = 1.5f): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).addPath(
        pathData = addPathNodes(pathData),
        stroke = SolidColor(Color.White),
        strokeLineWidth = strokeWidth,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()

object GaugeIcons {

    val Gauge: ImageVector = lineIcon(
        "Gauge",
        "M12 14l4-4 M3.34 19a10 10 0 1 1 17.32 0"
    )

    val Spend: ImageVector = lineIcon(
        "Spend",
        "M3 8.5a3 3 0 0 1 3-3h12a3 3 0 0 1 3 3v7a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3z M3 10.8h18 M6.5 15.2h3"
    )

    val Sliders: ImageVector = lineIcon(
        "Sliders",
        "M4 7h4 M12 7h8 M4 12h10 M18 12h2 M4 17h6 M14 17h6 " +
            "M10 5a2 2 0 1 0 0 4 2 2 0 0 0 0-4z " +
            "M16 10a2 2 0 1 0 0 4 2 2 0 0 0 0-4z " +
            "M12 15a2 2 0 1 0 0 4 2 2 0 0 0 0-4z"
    )

    val Refresh: ImageVector = lineIcon(
        "Refresh",
        "M3.5 12a8.5 8.5 0 0 1 14.6-5.9 M20.5 4v5h-5 " +
            "M20.5 12a8.5 8.5 0 0 1-14.6 5.9 M3.5 20v-5h5"
    )

    val ChevronRight: ImageVector = lineIcon("ChevronRight", "M9.5 6l6 6-6 6")

    val ChevronDown: ImageVector = lineIcon("ChevronDown", "M6 9.5l6 6 6-6")

    val ArrowLeft: ImageVector = lineIcon("ArrowLeft", "M19 12H5 M11.5 18.5L5 12l6.5-6.5")

    val ArrowUp: ImageVector = lineIcon("ArrowUp", "M12 19V5.5 M5.5 12L12 5.5 18.5 12")

    val ArrowDown: ImageVector = lineIcon("ArrowDown", "M12 5v13.5 M18.5 12L12 18.5 5.5 12")

    val Plus: ImageVector = lineIcon("Plus", "M12 5.5v13 M5.5 12h13")

    val Check: ImageVector = lineIcon("Check", "M20 6.5L9 17.5l-5-5")

    val Close: ImageVector = lineIcon("Close", "M18 6L6 18 M6 6l12 12")

    val Alert: ImageVector = lineIcon(
        "Alert",
        "M10.3 4.9L2.2 18.6a2 2 0 0 0 1.7 3h16.2a2 2 0 0 0 1.7-3L13.7 4.9a2 2 0 0 0-3.4 0z " +
            "M12 9.5v4.2 M12 17.4h.01"
    )

    val External: ImageVector = lineIcon(
        "External",
        "M15 3.5h5.5V9 M10.5 13.5L20.5 3.5 " +
            "M20.5 14v5a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2v-13a2 2 0 0 1 2-2h5"
    )

    val Link: ImageVector = lineIcon(
        "Link",
        "M10 13.5a4.5 4.5 0 0 0 6.8.5l2.7-2.7a4.5 4.5 0 0 0-6.4-6.4l-1.5 1.6 " +
            "M14 10.5a4.5 4.5 0 0 0-6.8-.5l-2.7 2.7a4.5 4.5 0 0 0 6.4 6.4l1.5-1.6"
    )

    val Lock: ImageVector = lineIcon(
        "Lock",
        "M5.5 11.5a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2h-9a2 2 0 0 1-2-2z " +
            "M8.5 9.5V6.8a3.5 3.5 0 0 1 7 0v2.7"
    )

    val Trash: ImageVector = lineIcon(
        "Trash",
        "M4.5 7h15 M9.5 7V5.5a1 1 0 0 1 1-1h3a1 1 0 0 1 1 1V7 " +
            "M6.5 7l.9 12a1.5 1.5 0 0 0 1.5 1.4h6.2a1.5 1.5 0 0 0 1.5-1.4l.9-12"
    )

    val Clock: ImageVector = lineIcon(
        "Clock",
        "M12 20.5a8.5 8.5 0 1 0 0-17 8.5 8.5 0 0 0 0 17z M12 7.5v5l3 1.8"
    )

    val Info: ImageVector = lineIcon(
        "Info",
        "M12 20.5a8.5 8.5 0 1 0 0-17 8.5 8.5 0 0 0 0 17z M12 11.5v5 M12 8h.01"
    )

    val Pencil: ImageVector = lineIcon(
        "Pencil",
        "M16.8 3.6a2.6 2.6 0 0 1 3.6 3.6L7.6 20 3 21.5 4.5 17z"
    )

    val Bell: ImageVector = lineIcon(
        "Bell",
        "M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9 M10.3 21a1.94 1.94 0 0 0 3.4 0"
    )

    val BellOff: ImageVector = lineIcon(
        "BellOff",
        "M8.7 3A6 6 0 0 1 18 8c0 2.6.4 4.6.9 6 M17 17H3s3-2 3-9c0-.9.2-1.7.5-2.4 " +
            "M10.3 21a1.94 1.94 0 0 0 3.4 0 M2 2l20 20"
    )

    val Battery: ImageVector = lineIcon(
        "Battery",
        "M4 7h12a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2z M22 11v2 M6 12h4"
    )

    val BatteryWarning: ImageVector = lineIcon(
        "BatteryWarning",
        "M4 7h12a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2z M22 11v2 M10 10v3 M10 15.2v.1"
    )

    val Chart: ImageVector = lineIcon(
        "Chart",
        "M4 19.5V4.5 M4 19.5h16 M7.5 16l3.5-4.5 3 2.5 4.5-6"
    )
}
