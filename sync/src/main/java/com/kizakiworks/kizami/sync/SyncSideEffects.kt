package com.kizakiworks.kizami.sync

import android.content.Context
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 同步完成後要順帶做的事(目前只有:更新 widget)。
 *
 * 用登記制而不是讓 `:sync` 直接依賴 `:widget`——依賴方向是 widget → sync,
 * 反過來接就會變成循環。`:app` 在啟動時把 widget 的更新動作掛進來。
 */
object SyncSideEffects {

    fun interface SideEffect {
        suspend fun run(context: Context)
    }

    private val effects = CopyOnWriteArrayList<SideEffect>()

    fun register(effect: SideEffect) {
        effects += effect
    }

    suspend fun dispatch(context: Context) {
        effects.forEach { runCatching { it.run(context) } }
    }
}
