package com.kizakiworks.kizami.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.datastore.AppLanguageStore
import com.kizakiworks.kizami.core.datastore.GaugeSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 常駐前景服務:把 app 釘在背景活著,自己跑同步迴圈。
 *
 * **為什麼非它不可**:WorkManager 在 MIUI 這類系統上會被砍,同步很少真的跑,
 * 畫面上的數字就一直是舊的。
 *
 * **它自己跑迴圈,不排 WorkManager**:光靠前景服務讓「行程」活著還不夠,
 * WorkManager 的排程本身仍會被 Doze / MIUI 節流。真正可靠的是這裡自己 `delay` + `syncAll`,
 * 每次醒來抓一把短 wakelock 確保跑得完。
 *
 * 使用者可在設定關掉(`keepAliveService`)——關掉就退回 WorkManager,那條較省電但較不可靠。
 */
class UsageMonitorService : Service() {

    /** 套用 app 內選的語言:通知、widget 設定頁、服務裡取字串都靠這一層。 */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguageStore.wrap(base))
    }

    private val scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!tryStartInForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        // onStartCommand 會被叫好幾次(重啟、redeliver),迴圈只該有一份
        if (loop?.isActive != true) {
            loop = scope.launch { runLoop() }
        }
        // 被系統殺掉後自動重建;不重投 intent,迴圈自己會從設定重新讀狀態
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun runLoop() {
        val graph = DataGraph.get(this)
        val power = getSystemService<PowerManager>()

        while (scope.isActive) {
            // 使用者中途關掉常駐或自動同步就自己收工,不必等外面來停
            val settings = graph.settings.current()
            if (!settings.autoSync || !settings.keepAliveService) {
                stopSelf()
                return
            }

            // 不符合條件就跳過這一輪;連回 Wi-Fi 時還有 WorkManager 那條會補上
            if (AutoSyncGate.allows(this, settings.wifiOnly)) runCatching { syncOnce(power) }

            // 等到時間到,或使用者改了同步設定(改成 5 分鐘不該還要先等完原本的 60 分鐘)
            withTimeoutOrNull(settings.syncInterval.minutes * 60_000L) {
                graph.settings.settings.first { it.syncKey() != settings.syncKey() }
            }
        }
    }

    /** 會影響這個迴圈的設定。其他設定(排序、通知…)變了不必叫醒它。 */
    private fun GaugeSettings.syncKey() = listOf(autoSync, keepAliveService, syncInterval, wifiOnly)

    /** 抓一把有逾時的 wakelock 把同步跑完,免得 Doze 中途把 CPU 收走。 */
    private suspend fun syncOnce(power: PowerManager?) {
        val wakeLock = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKELOCK_TAG)?.apply {
            setReferenceCounted(false)
            acquire(WAKELOCK_TIMEOUT_MILLIS)
        }
        try {
            SyncOrchestrator.from(applicationContext).syncAll(force = false)
            withContext(kotlinx.coroutines.Dispatchers.Default) {
                with(UsageNotifier(applicationContext)) {
                    runCatching { notifyThresholdsCrossed() }
                    runCatching { notifyWindowResets() }
                }
                SyncSideEffects.dispatch(applicationContext)
            }
        } finally {
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
        }
    }

    /** 系統在背景自動重建服務時,一樣可能不准進前景(見 [start])。 */
    private fun tryStartInForeground(): Boolean = try {
        startInForeground()
        true
    } catch (e: IllegalStateException) {
        Log.w(LOG_TAG, "startForeground refused", e)
        false
    }

    private fun startInForeground() {
        ensureChannel()

        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            PendingIntent.getActivity(
                this,
                0,
                launch,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        // 小圖示用品牌的 ic_stat_kizami(純白、只有 alpha,系統自己上色)。原本的 stat_notify_sync
        // 是「同步中」的箭頭,而這則通知是常駐的,掛著它會讓人以為 app 一直在同步
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_stat_kizami)
            .setContentTitle(getString(R.string.monitor_notification_title))
            .setContentText(getString(R.string.monitor_notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setSilent(true)
            .build()

        // API 34+ 用 SPECIAL_USE(無時數上限);29–33 用 dataSync;更早的沒有型別
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

            else -> startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        val manager = getSystemService<NotificationManager>() ?: return
        if (manager.getNotificationChannel(CHANNEL_MONITOR) != null) return
        val channel = NotificationChannel(
            CHANNEL_MONITOR,
            getString(R.string.monitor_channel_name),
            // MIN:不出聲、不亮燈、盡量收進抽屜底下。這只是「服務在跑」的必要提示,不是通知
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = getString(R.string.monitor_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val LOG_TAG = "UsageMonitor"
        private const val CHANNEL_MONITOR = "gauge_monitor"
        private const val NOTIFICATION_ID = 4201
        private const val WAKELOCK_TAG = "kizami:usage_monitor"
        private const val WAKELOCK_TIMEOUT_MILLIS = 90_000L

        /**
         * 啟動(或確保正在跑)。
         *
         * Android 12+ 不准背景中的 app 起前景服務(除非已關掉電池最佳化或剛開機),會丟
         * `ForegroundServiceStartNotAllowedException`。行程常是被 WorkManager 或小工具在背景拉起來的,
         * 沒接住就整個 app 閃退。接住後這段時間靠 WorkManager 同步,使用者打開 app 時
         * MainActivity 會再試一次。
         *
         * @return 有沒有成功送出啟動。
         */
        fun start(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context, Intent(context, UsageMonitorService::class.java))
            true
        } catch (e: IllegalStateException) {
            Log.w(LOG_TAG, "foreground service start refused", e)
            false
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, UsageMonitorService::class.java))
        }
    }
}
