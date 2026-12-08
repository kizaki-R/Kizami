@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.kizakiworks.kizami.core.designsystem.component

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

/**
 * 共享元素轉場的兩把 local(磚 → 詳情頁的展開)。
 *
 * 為什麼用 local 而不是參數:儀表板磚與詳情頁的 sharedBounds 需要 NavHost 提供的 scope,
 * 若從 GaugeApp 一路傳進 DashboardScreen / DetailScreen,就得改兩個不該碰的檔案。
 * 預設 null:沒有 NavHost(預覽、單元測試)時 modifier 原樣回傳,不會崩。
 */
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalNavAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * 磚與詳情頁共用同一個 key(`provider-<key>`),兩端的邊界會互相補間。
 * 兩把 local 缺一就直接回傳原 modifier:那代表不在共享轉場的範圍內,照常排版即可。
 */
@Composable
@Suppress("UnusedParameter") // 停用期間保留 key 參數,接回 sharedBounds 時直接用
fun Modifier.providerSharedBounds(key: String): Modifier {
    // 暫時停用(實機閃退):haze 把 Compose animation 拉到 1.10.0,
    // 但 sharedBounds 是用 1.7.6 編譯的,簽章對不上會 NoSuchMethodError 讓 app 開不起來。
    // 等版本對齊後再把下面的 sharedBounds 接回來。
    return this
}
