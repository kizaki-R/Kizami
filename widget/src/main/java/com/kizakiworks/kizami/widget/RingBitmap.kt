package com.kizakiworks.kizami.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

/**
 * Glance 底層是 RemoteViews:沒有自訂繪製、沒有 Canvas composable。
 * 所以進度環在 app 進程裡先畫成 Bitmap,再當成 Image 餵給 widget。
 *
 * 以 2 倍尺寸輸出再讓系統縮放,邊緣才不會有鋸齒。
 */
object RingBitmap {

    private const val START_ANGLE = 135f
    private const val SWEEP_ANGLE = 270f

    fun draw(
        sizePx: Int,
        utilizationPct: Float?,
        ringColor: Int,
        trackColor: Int,
        strokeWidthPx: Float
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            strokeCap = Paint.Cap.ROUND
        }

        val inset = strokeWidthPx / 2f
        val bounds = RectF(inset, inset, sizePx - inset, sizePx - inset)

        paint.color = trackColor
        canvas.drawArc(bounds, START_ANGLE, SWEEP_ANGLE, false, paint)

        if (utilizationPct != null && utilizationPct > 0.5f) {
            paint.color = ringColor
            canvas.drawArc(
                bounds,
                START_ANGLE,
                SWEEP_ANGLE * (utilizationPct.coerceIn(0f, 100f) / 100f),
                false,
                paint
            )
        }

        return bitmap
    }
}
