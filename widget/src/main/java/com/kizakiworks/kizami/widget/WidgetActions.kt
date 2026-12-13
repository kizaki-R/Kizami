package com.kizakiworks.kizami.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import com.kizakiworks.kizami.sync.SyncScheduler

/**
 * widget 上的 ↻。丟一次性 work 給 WorkManager 而不是自己在這裡打網路——
 * ActionCallback 的執行時間有限,而且節流邏輯要跟 app 共用同一套。
 */
class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        SyncScheduler.syncNow(context)
        // 兩種小工具共用這顆 ↻,所以兩種都重畫
        WidgetUpdater.updateAll(context)
    }
}

/**
 * 給 `:app` 掛進 SyncSideEffects 用:任何一次成功同步之後順手重繪 widget。
 * 這是「免費的即時性」——widget 不必自己排程也能跟上。
 */
object WidgetUpdater {
    suspend fun updateAll(context: Context) {
        val manager = GlanceAppWidgetManager(context)
        val tile = GaugeWidget()
        manager.getGlanceIds(GaugeWidget::class.java).forEach { id -> tile.update(context, id) }
        // 橫向兩種樣式各是獨立的小工具類別,getGlanceIds 要逐一問
        val wides = listOf(
            GaugeWideWidget() to GaugeWideWidget::class.java,
            GaugeWideListWidget() to GaugeWideListWidget::class.java
        )
        wides.forEach { (widget, type) ->
            manager.getGlanceIds(type).forEach { id -> widget.update(context, id) }
        }
    }
}
