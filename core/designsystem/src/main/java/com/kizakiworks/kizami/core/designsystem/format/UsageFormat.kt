package com.kizakiworks.kizami.core.designsystem.format

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import com.kizakiworks.kizami.core.designsystem.R
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.roundToLong
import kotlinx.coroutines.delay

/**
 * 每 30 秒推一次「現在」。倒數計時**永遠本地算**,不靠輪詢——
 * 這是為什麼卡片可以離線也顯示正確的剩餘時間。
 */
@Composable
fun rememberNow(period: Duration = Duration.ofSeconds(30)): State<Instant> =
    produceState(initialValue = Instant.now(), period) {
        while (true) {
            value = Instant.now()
            delay(period.toMillis())
        }
    }

@Composable
fun windowLabel(snapshot: UsageSnapshot?): String {
    if (snapshot == null) return stringResource(R.string.ds_window_unknown)
    val base = when (snapshot.windowType) {
        WindowType.FIVE_HOUR -> stringResource(R.string.ds_window_session)
        WindowType.WEEKLY -> stringResource(R.string.ds_window_weekly)
        WindowType.MONTHLY -> stringResource(R.string.ds_window_monthly)
        WindowType.CREDIT -> stringResource(R.string.ds_window_credit)
        WindowType.BALANCE -> stringResource(R.string.ds_window_balance)
    }
    val scope = snapshot.scope ?: return base
    return "$base · ${scopeLabel(snapshot.provider, scope)}"
}

/**
 * scope 的顯示名。Gemini 的 `claude` scope 其實是「Claude 與 GPT 模型」那一池(Antigravity 的第二個共用池),
 * 不是單指 Claude,更不是 Gemini 自己的窗口——所以要講清楚。其餘維持原樣(Claude 的 opus / sonnet)。
 */
@Composable
private fun scopeLabel(provider: ProviderId, scope: String): String =
    if (provider == ProviderId.GEMINI && scope == GEMINI_CLAUDE_GPT_SCOPE) {
        stringResource(R.string.ds_scope_claude_gpt)
    } else {
        scope.replaceFirstChar { c -> c.uppercase() }
    }

/** `GeminiQuotaParser` 給「Claude 與 GPT」那一池的 scope。designsystem 不能依賴 connector,所以這裡複述一次。 */
private const val GEMINI_CLAUDE_GPT_SCOPE = "claude"

/** 「2h 14m 後重置」。取整到分鐘,低於 5 分鐘改講「即將重置」避免假精確。 */
@Composable
fun resetCountdown(resetsAt: Instant?, now: Instant): String? {
    if (resetsAt == null) return null
    val left = Duration.between(now, resetsAt)
    if (left.isNegative || left.isZero) return stringResource(R.string.ds_reset_now)

    val totalMinutes = left.toMinutes()
    return when {
        totalMinutes < 5 -> stringResource(R.string.ds_reset_soon)
        totalMinutes < 60 -> stringResource(R.string.ds_reset_in_minutes, totalMinutes)
        totalMinutes < 60 * 24 ->
            stringResource(R.string.ds_reset_in_hours, totalMinutes / 60, totalMinutes % 60)
        else -> stringResource(R.string.ds_reset_in_days, left.toDays())
    }
}

/** 資料鮮度。「剛剛 / 3 分鐘前 / 2 小時前 / 昨天」。 */
@Composable
fun freshness(fetchedAt: Instant?, now: Instant): String {
    if (fetchedAt == null) return stringResource(R.string.ds_never_updated)
    val age = Duration.between(fetchedAt, now)
    val minutes = age.toMinutes()
    return when {
        minutes < 1 -> stringResource(R.string.ds_updated_just_now)
        minutes < 60 -> stringResource(R.string.ds_updated_minutes, minutes)
        minutes < 60 * 24 -> stringResource(R.string.ds_updated_hours, minutes / 60)
        else -> stringResource(R.string.ds_updated_days, age.toDays())
    }
}

/** $1,234.50 / $12.34 / $0.004——小數位依量級變,不要一律兩位。 */
fun formatUsd(value: Double): String = when {
    value == 0.0 -> "$0"
    value >= 100 -> String.format(Locale.US, "$%,.0f", value)
    value >= 1 -> String.format(Locale.US, "$%,.2f", value)
    value >= 0.01 -> String.format(Locale.US, "$%.3f", value)
    else -> String.format(Locale.US, "$%.4f", value)
}

fun formatCurrency(value: Double, currency: String?): String = when (currency) {
    null, "USD" -> formatUsd(value)
    "CNY" -> String.format(Locale.US, "¥%,.2f", value)
    else -> String.format(Locale.US, "%,.2f %s", value, currency)
}

fun formatCount(value: Double): String =
    if (value >= 1000) String.format(Locale.US, "%,.0f", value) else value.roundToLong().toString()
