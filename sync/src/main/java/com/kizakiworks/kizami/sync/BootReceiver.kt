package com.kizakiworks.kizami.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.kizakiworks.kizami.core.data.DataGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 開機後把常駐服務重新拉起來。
 *
 * 靠 `RECEIVE_BOOT_COMPLETED`——不然重開機一次,前景服務就沒了,
 * session 又開始無人續命。只在「已經完成連接」且「使用者沒關掉開關」時才起,
 * 不然一個還沒設定過的空 app 開機就彈常駐通知,很惱人。
 *
 * ⚠ MIUI 另外有「自動啟動」授權,沒開的話這個廣播根本收不到——那要使用者手動允許,
 * 程式碼強迫不來。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED &&
            intent?.action != "android.intent.action.QUICKBOOT_POWERON"
        ) {
            return
        }

        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val settings = DataGraph.get(app).settings.current()
                if (settings.onboarded && settings.keepAliveService) {
                    UsageMonitorService.start(app)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
