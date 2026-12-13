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

    /**
     * 同心雙環:外圈 = 主窗口(5H)、內圈 = 次窗口(週)。兩圈都從正上方順時針畫,跟 app 儀表板的同心圓一致。
     * 次窗口為 null 時只畫外圈。
     */
    fun drawDouble(
        sizePx: Int,
        outerPct: Float?,
        outerColor: Int,
        innerPct: Float?,
        innerColor: Int?,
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
        fun ring(inset: Float, pct: Float?, color: Int) {
            val bounds = RectF(inset, inset, sizePx - inset, sizePx - inset)
            paint.color = trackColor
            canvas.drawArc(bounds, 0f, 360f, false, paint)
            if (pct != null && pct > 0.5f) {
                paint.color = color
                canvas.drawArc(bounds, -90f, 360f * (pct.coerceIn(0f, 100f) / 100f), false, paint)
            }
        }
        ring(strokeWidthPx / 2f, outerPct, outerColor)
        if (innerColor != null) ring(strokeWidthPx * 1.5f + strokeWidthPx * 0.35f, innerPct, innerColor)
        return bitmap
    }

    /** 完整的圓環(從正上方順時針畫),給 2×4 的五格用;跟 app 儀表板上的環一致。 */
    fun drawFull(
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
        canvas.drawArc(bounds, 0f, 360f, false, paint)

        if (utilizationPct != null && utilizationPct > 0.5f) {
            paint.color = ringColor
            canvas.drawArc(bounds, -90f, 360f * (utilizationPct.coerceIn(0f, 100f) / 100f), false, paint)
        }
        return bitmap
    }

    /** 橫向細進度條(圓角)。寬高用 px 直接給,Glance 端以 3 倍密度的 dp 尺寸顯示。 */
    fun drawBar(widthPx: Int, heightPx: Int, pct: Float?, color: Int, trackColor: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx.coerceAtLeast(2), heightPx.coerceAtLeast(2), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = heightPx / 2f
        paint.color = trackColor
        canvas.drawRoundRect(RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat()), radius, radius, paint)
        if (pct != null && pct > 0.5f) {
            paint.color = color
            val w = (widthPx * pct.coerceIn(0f, 100f) / 100f).coerceAtLeast(heightPx.toFloat())
            canvas.drawRoundRect(RectF(0f, 0f, w, heightPx.toFloat()), radius, radius, paint)
        }
        return bitmap
    }
}
