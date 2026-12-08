package com.kizakiworks.kizami.feature.onboarding

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService

/**
 * 登入期間的短命前景服務。**它什麼都不做**,存在的目的是讓 app 行程不被系統凍結。
 *
 * 使用者授權時人在瀏覽器裡,我們在背景;本機 server 與 device code 輪詢卻都活在這個行程。
 * MIUI / MagicOS 這類系統凍結背景行程很積極,凍住的話瀏覽器導回 127.0.0.1 會一直轉圈,
 * 使用者只能手動切回來。第一次連接時還沒有任何常駐服務,剛好是最容易中的情況。
 *
 * 用 `shortService` 型別:不需要額外權限,系統約三分鐘後收回,足夠完成一次登入。
 * 超時後退回原本行為(切回 app 時接手),不影響流程本身。
 */
class LoginKeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    // 在 onCreate 就進前景:使用者若立刻取消,stopService 搶在 onStartCommand 之前會讓系統判定
    // 「啟動了前景服務卻沒進前景」而閃退
    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
        } else {
            startForeground(NOTIFICATION_ID, notification())
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    // 超時不自己停會 ANR
    override fun onTimeout(startId: Int) {
        stopSelf()
    }

    private fun notification(): Notification = NotificationCompat.Builder(this, CHANNEL_LOGIN)
        .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
        .setContentTitle(getString(R.string.onboarding_keepalive_title))
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setSilent(true)
        .build()

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_LOGIN,
            getString(R.string.onboarding_keepalive_channel),
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService<NotificationManager>()?.createNotificationChannel(channel)
    }

    private companion object {
        const val CHANNEL_LOGIN = "kizami_login"
        const val NOTIFICATION_ID = 4301
    }
}

/** 這個 composable 在畫面上多久,服務就開多久。 */
@Composable
internal fun KeepAliveWhileSigningIn() {
    val context = LocalContext.current.applicationContext
    DisposableEffect(context) {
        val intent = Intent(context, LoginKeepAliveService::class.java)
        startQuietly(context, intent)
        onDispose { context.stopService(intent) }
    }
}

/** 起不來(系統拒絕背景啟動)就算了:這只是輔助,少了它登入流程照走。 */
private fun startQuietly(context: Context, intent: Intent) {
    runCatching { ContextCompat.startForegroundService(context, intent) }
}
