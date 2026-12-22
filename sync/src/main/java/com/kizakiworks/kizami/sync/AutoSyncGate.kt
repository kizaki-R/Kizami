package com.kizakiworks.kizami.sync

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.core.content.getSystemService

/**
 * 常駐服務的迴圈這一輪該不該自動同步。
 *
 * WorkManager 那條路由系統照 Constraints 把關(見 [SyncScheduler]),但服務自己 `delay` 自己跑,
 * 不會有人替它擋。條件要跟 SyncScheduler 的一致,否則「僅 Wi-Fi」只對其中一條路有效。
 */
internal object AutoSyncGate {

    fun allows(context: Context, wifiOnly: Boolean): Boolean = allows(
        wifiOnly = wifiOnly,
        unmetered = isUnmetered(context),
        batteryLow = isBatteryLow(context)
    )

    internal fun allows(wifiOnly: Boolean, unmetered: Boolean, batteryLow: Boolean): Boolean =
        !batteryLow && (!wifiOnly || unmetered)

    /** 電量低於門檻且沒在充電。讀不到電量時當作不低,寧可多同步一次也不要永遠停住。 */
    internal fun isLow(level: Int, scale: Int, charging: Boolean): Boolean =
        !charging && level >= 0 && scale > 0 && level * 100 <= scale * LOW_BATTERY_PERCENT

    /** 用「不計量」而不是「是不是 Wi-Fi」判斷:手機分享的熱點也是 Wi-Fi,但花的是行動流量。 */
    private fun isUnmetered(context: Context): Boolean {
        val manager = context.getSystemService<ConnectivityManager>() ?: return false
        return manager.getNetworkCapabilities(manager.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }

    private fun isBatteryLow(context: Context): Boolean {
        // receiver 傳 null 只是讀目前的 sticky 廣播,不會真的註冊
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        return isLow(
            level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
            scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
            charging = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        )
    }

    private const val LOW_BATTERY_PERCENT = 15
}
