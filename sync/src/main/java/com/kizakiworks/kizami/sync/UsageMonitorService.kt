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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import com.kizakiworks.kizami.core.data.DataGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 常駐前景服務:把 app 釘在背景活著,自己跑同步迴圈。
 *
 * **為什麼非它不可**:
 * WorkManager 在 MIUI 上會被砍,同步很少真的跑,於是 session cookie 不被滾新、
 * 幾週就過期。只要服務活著、迴圈照跑,每次成功同步就把 session 往後滾(見 [CookieRefresh]),
 * cookie 便不會死。
 *
 * **它自己跑迴圈,不排 WorkManager**:光靠前景服務讓「行程」活著還不夠,
 * WorkManager 的排程本身仍會被 Doze / MIUI 節流。真正可靠的是這裡自己 `delay` + `syncAll`,
 * 每次醒來抓一把短 wakelock 確保跑得完。
 *
 * 使用者可在設定關掉(`keepAliveService`)——關掉就退回 WorkManager,那條較省電但較不可靠。
 */
class UsageMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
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
            // 使用者中途關掉開關就自己收工,不必等外面來停
            val settings = graph.settings.current()
            if (!settings.keepAliveService) {
                stopSelf()
                return
            }

            runCatching { syncOnce(power) }

            // MANUAL(0)時仍然要刷新,不然 session 照樣死——keepAlive 開著本身就代表
            // 「我要背景保鮮」。用一個保守的預設頻率,不套使用者「手動」的語意
            val minutes = settings.syncInterval.minutes.takeIf { it > 0 } ?: KEEPALIVE_DEFAULT_MINUTES
            delay(minutes * 60_000L)
        }
    }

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
        private const val CHANNEL_MONITOR = "gauge_monitor"
        private const val NOTIFICATION_ID = 4201
        private const val WAKELOCK_TAG = "kizami:usage_monitor"
        private const val WAKELOCK_TIMEOUT_MILLIS = 90_000L
        private const val KEEPALIVE_DEFAULT_MINUTES = 30

        /** 啟動(或確保正在跑)。從前景 context 或開機廣播呼叫都可以。 */
        fun start(context: Context) {
            val intent = Intent(context, UsageMonitorService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, UsageMonitorService::class.java))
        }
    }
}
