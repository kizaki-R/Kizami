package com.kizakiworks.kizami.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.data.counted
import com.kizakiworks.kizami.core.database.NotificationMarkEntity
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.Subscription
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.flow.first

/**
 * 本地通知。三種:用量警告、窗口重置完成、扣款日提醒。
 *
 * 全部預設靜音——這些訊息沒有一則值得打斷任何事。
 * 去重一律靠 `notification_marks`,鍵是「窗口 × 門檻 × 窗口版本」。
 */
class UsageNotifier(private val context: Context) {

    private val graph = DataGraph.get(context)
    private val marks = graph.database.notificationMarkDao()

    // ── 用量警告 ────────────────────────────────────────────────────────────

    suspend fun notifyThresholdsCrossed(now: Instant = Instant.now()) {
        val settings = graph.settings.settings.first()
        val thresholds = buildList {
            if (settings.notifyThreshold95) add(95)
            if (settings.notifyThreshold80) add(80)
        }
        if (thresholds.isEmpty() || !canNotify()) return

        ensureUsageChannel()

        val visible = settings.visibleProviders.toSet()
        graph.usage.observeLatest().first().asSequence()
            .filter { it.provider in visible }
            .filter { it.windowType != WindowType.BALANCE }
            .forEach { snapshot ->
                val pct = snapshot.utilizationPct ?: return@forEach
                // 只發最高的那個已跨越門檻,避免 80 和 95 連發兩則
                val crossed = thresholds.firstOrNull { pct >= it } ?: return@forEach
                val version = snapshot.windowVersion()
                if (alreadyMarked(snapshot.windowKey, crossed, version)) return@forEach

                postUsage(snapshot, crossed)
                mark(snapshot.windowKey, crossed, version, now)
            }
    }

    // ── 窗口重置完成 ────────────────────────────────────────────────────────

    /**
     * 只有在**先前真的警告過**的窗口重置時才通知。
     *
     * 一個從沒接近上限的窗口重置了,對使用者毫無意義;
     * 「你昨晚卡住的那個額度回來了」才值得一則通知。
     */
    suspend fun notifyWindowResets(now: Instant = Instant.now()) {
        val settings = graph.settings.settings.first()
        if (!settings.notifyReset || !canNotify()) return

        ensureUsageChannel()

        val visible = settings.visibleProviders.toSet()
        graph.usage.observeLatest().first().asSequence()
            .filter { it.provider in visible }
            .filter { it.windowType != WindowType.BALANCE }
            .forEach { snapshot ->
                val warnedVersion = marks.lastWarnedVersion(snapshot.windowKey) ?: return@forEach
                if (!hasReset(warnedVersion, snapshot.windowVersion(), now.toEpochMilli())) return@forEach
                // 記的是「哪個被警告過的窗口」已經通知過重置,不是新窗口的版本:新窗口還沒開始用之前,
                // ChatGPT 每次都回「現在 + 5 小時」,拿它當版本會每次同步都再通知一次。
                // 上限不設,是因為舊版 app 留下的紀錄存的是新窗口的版本
                val from = warnedVersion - RESET_JITTER_MILLIS
                if (marks.isMarkedBetween(snapshot.windowKey, RESET_MARK, from, Long.MAX_VALUE) > 0) return@forEach

                postReset(snapshot)
                mark(snapshot.windowKey, RESET_MARK, warnedVersion, now)
            }
    }

    // ── 扣款日 ──────────────────────────────────────────────────────────────

    suspend fun notifyBillingDue(today: LocalDate = LocalDate.now()) {
        val settings = graph.settings.settings.first()
        if (!settings.notifyBilling || !canNotify()) return

        val due = graph.subscriptions.all().counted(settings.visibleProviders).filter { it.billingDay != null }
        if (due.isEmpty()) return

        ensureBillingChannel()

        due.forEach { subscription ->
            val day = subscription.billingDay ?: return@forEach
            // 2 月沒有 31 號:設 31 的方案在短月落在最後一天
            val effectiveDay = minOf(day, today.lengthOfMonth())
            if (today.dayOfMonth != effectiveDay) return@forEach

            val key = "billing/${subscription.provider.key}"
            val version = today.withDayOfMonth(1).toEpochDay()
            if (marks.isMarked(key, BILLING_MARK, version) > 0) return@forEach

            postBilling(subscription)
            mark(key, BILLING_MARK, version, Instant.now())
        }
    }

    suspend fun pruneMarks(now: Instant = Instant.now()) {
        marks.prune(now.minus(Duration.ofDays(90)).toEpochMilli())
    }

    // ── 內部 ────────────────────────────────────────────────────────────────

    private suspend fun alreadyMarked(windowKey: String, threshold: Int, version: Long): Boolean =
        marks.isMarkedBetween(windowKey, threshold, version - RESET_JITTER_MILLIS, version + RESET_JITTER_MILLIS) > 0

    private suspend fun mark(windowKey: String, threshold: Int, version: Long, at: Instant) {
        marks.mark(NotificationMarkEntity(windowKey, threshold, version, at.toEpochMilli()))
    }

    private fun postUsage(snapshot: UsageSnapshot, threshold: Int) {
        val brand = ProviderCatalog.brand(snapshot.provider)
        post(
            channelId = CHANNEL_USAGE,
            id = snapshot.windowKey.hashCode(),
            title = context.getString(R.string.sync_notification_title, brand.displayName, threshold),
            body = context.getString(
                R.string.sync_notification_body,
                context.getString(snapshot.windowType.labelRes()),
                snapshot.utilizationPct?.toInt() ?: 0
            )
        )
    }

    private fun postReset(snapshot: UsageSnapshot) {
        val brand = ProviderCatalog.brand(snapshot.provider)
        post(
            channelId = CHANNEL_USAGE,
            id = ("reset" + snapshot.windowKey).hashCode(),
            title = context.getString(R.string.sync_reset_title, brand.displayName),
            body = context.getString(
                R.string.sync_reset_body,
                context.getString(snapshot.windowType.labelRes())
            )
        )
    }

    private fun postBilling(subscription: Subscription) {
        val brand = ProviderCatalog.brand(subscription.provider)
        val price = String.format(Locale.US, "$%.2f", subscription.monthlyPriceUsd)
        val plan = subscription.planName.takeIf { it.isNotBlank() }
        post(
            channelId = CHANNEL_BILLING,
            id = ("billing" + subscription.provider.key).hashCode(),
            title = context.getString(R.string.sync_billing_title, brand.displayName),
            body = if (plan != null) {
                context.getString(R.string.sync_billing_body, price, plan)
            } else {
                context.getString(R.string.sync_billing_body_no_plan, price)
            }
        )
    }

    private fun post(channelId: String, id: Int, title: String, body: String) {
        // 跟常駐通知用同一個品牌小圖示:系統的同步箭頭跟「用量警告、重置完成、扣款提醒」的內容無關
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_kizami)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSilent(true)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        runCatching { NotificationManagerCompat.from(context).notify(id, notification) }
    }

    private fun canNotify(): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun ensureUsageChannel() = ensureChannel(
        id = CHANNEL_USAGE,
        name = R.string.sync_channel_usage,
        description = R.string.sync_channel_usage_desc
    )

    private fun ensureBillingChannel() = ensureChannel(
        id = CHANNEL_BILLING,
        name = R.string.sync_channel_billing,
        description = R.string.sync_channel_billing_desc
    )

    private fun ensureChannel(id: String, name: Int, description: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(id) != null) return

        manager.createNotificationChannel(
            NotificationChannel(id, context.getString(name), NotificationManager.IMPORTANCE_LOW).apply {
                this.description = context.getString(description)
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    private companion object {
        const val CHANNEL_USAGE = "gauge_usage_alerts"
        const val CHANNEL_BILLING = "gauge_billing"

        /** 用負數當「非門檻」的標記種類,不會跟 80/95 撞。 */
        const val RESET_MARK = -1
        const val BILLING_MARK = -2
    }
}

/**
 * 同一個窗口的重置時刻容許的誤差。端點每次回的時刻可能差幾秒,不能當成新窗口;
 * 最短的窗口是 5 小時,取 5 分鐘不會把前後兩個窗口誤認成同一個。
 */
internal const val RESET_JITTER_MILLIS = 5 * 60 * 1000L

internal fun isSameWindow(a: Long, b: Long): Boolean = abs(a - b) <= RESET_JITTER_MILLIS

/**
 * 警告過的那個窗口是不是已經過去了。
 *
 * [current] 是 0(沒給重置時間)時只看時鐘:OpenCode Go 的新窗口在開始用之前不帶重置時間,
 * 等它有值才通知,就變成使用者已經在用了才說「額度回來了」。
 */
internal fun hasReset(warned: Long, current: Long, now: Long): Boolean = when {
    warned == 0L -> false
    current == 0L -> now > warned
    else -> !isSameWindow(warned, current)
}

/** 窗口的「版本」:重置時間明顯變了才是新窗口(見 [isSameWindow]),去重與重置偵測都靠這個。 */
private fun UsageSnapshot.windowVersion(): Long = resetsAt?.toEpochMilli() ?: 0L

private fun WindowType.labelRes(): Int = when (this) {
    WindowType.FIVE_HOUR -> R.string.sync_window_five_hour
    WindowType.WEEKLY -> R.string.sync_window_weekly
    WindowType.MONTHLY -> R.string.sync_window_monthly
    WindowType.CREDIT -> R.string.sync_window_credit
    WindowType.BALANCE -> R.string.sync_window_balance
}
