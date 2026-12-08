package com.kizakiworks.kizami.feature.onboarding

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.kizakiworks.kizami.core.designsystem.component.GaugeIcons
import com.kizakiworks.kizami.core.designsystem.component.GhostButton
import com.kizakiworks.kizami.core.designsystem.component.PillButton
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import kotlinx.coroutines.delay

/**
 * Custom Tabs 登入的兩個 app 內對話框。真正的登入發生在瀏覽器裡;
 * 這兩個小視窗只負責「等」與「接」:
 *
 * - [OAuthWaitingDialog]——loopback 家(Codex)。本機 server 在聽,
 *   使用者在瀏覽器完成後會自動回來,這裡只要給個取消的出口。
 * - [OAuthPasteDialog]——託管 callback 家(Claude)。對方頁面顯示一次性碼,
 *   使用者複製後貼回來。
 */
@Composable
fun OAuthWaitingDialog(
    providerName: String,
    onReopen: () -> Unit,
    onDismiss: () -> Unit,
    onSwitchFlow: (() -> Unit)? = null,
    @StringRes switchLabel: Int = R.string.onboarding_oauth_use_paste
) {
    Dialog(onDismissRequest = onDismiss) {
        OAuthDialogFrame(
            title = stringResource(R.string.onboarding_oauth_waiting_title),
            body = stringResource(R.string.onboarding_oauth_waiting_body, providerName)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 對話框只有約 300dp 寬,兩顆 50dp 的按鈕各吃一半,不然第二顆會被擠出框外
                GhostButton(
                    text = stringResource(R.string.onboarding_oauth_reopen),
                    icon = GaugeIcons.External,
                    onClick = onReopen,
                    modifier = Modifier.weight(1f)
                )
                GhostButton(
                    text = stringResource(R.string.onboarding_login_close),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
            }
            if (onSwitchFlow != null) {
                Spacer(Modifier.height(6.dp))
                // 自動接不回來時的逃生口:同一個帳號改走貼碼或代碼流程
                GhostButton(
                    text = stringResource(switchLabel),
                    onClick = onSwitchFlow,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
fun OAuthPasteDialog(
    providerName: String,
    onSubmit: (String) -> Unit,
    onReopen: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GaugeTheme.colors
    var input by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        OAuthDialogFrame(
            title = stringResource(R.string.onboarding_oauth_paste_title),
            body = stringResource(R.string.onboarding_oauth_paste_body, providerName)
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = {
                    Text(
                        text = stringResource(R.string.onboarding_oauth_paste_hint),
                        style = GaugeTheme.typography.body,
                        color = colors.textTertiary
                    )
                },
                textStyle = GaugeTheme.typography.body,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    focusedContainerColor = colors.bgBase,
                    unfocusedContainerColor = colors.bgBase,
                    focusedBorderColor = colors.accent.copy(alpha = 0.5f),
                    unfocusedBorderColor = colors.divider,
                    cursorColor = colors.accent
                )
            )
            Spacer(Modifier.height(14.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PillButton(
                    text = stringResource(R.string.onboarding_oauth_paste_confirm),
                    onClick = { onSubmit(input) },
                    enabled = input.isNotBlank(),
                    icon = GaugeIcons.Check,
                    modifier = Modifier.weight(1f)
                )
                GhostButton(
                    text = stringResource(R.string.onboarding_oauth_reopen),
                    onClick = onReopen,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * Device code 對話框:桌面 CLI 那種「畫面上的短碼 → 去網頁確認 → app 自己等」。
 *
 * 刻意**不自動開瀏覽器**:使用者得先看到碼(OpenAI 的頁面要手動輸入),
 * 而且他回到這個畫面時應該看見倒數與「正在等」,不是被 Custom Tab 蓋住。
 * 輪詢在 ViewModel 的協程裡,這裡只是顯示——切去瀏覽器再切回來不會中斷。
 */
@Composable
fun OAuthDeviceCodeDialog(
    providerName: String,
    flow: LoginFlow.DeviceCode,
    onOpenPage: () -> Unit,
    onRetry: () -> Unit,
    onFallback: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        when (flow.phase) {
            DeviceCodePhase.REQUESTING -> OAuthDialogFrame(
                title = stringResource(R.string.onboarding_device_requesting_title),
                body = stringResource(R.string.onboarding_device_requesting_body, providerName)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spinner()
                }
                Spacer(Modifier.height(14.dp))
                GhostButton(
                    text = stringResource(R.string.onboarding_login_close),
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            DeviceCodePhase.WAITING -> DeviceCodeWaiting(providerName, flow, onOpenPage, onDismiss)

            DeviceCodePhase.FAILED -> DeviceCodeFailed(flow, onRetry, onFallback, onDismiss)
        }
    }
}

@Composable
private fun DeviceCodeWaiting(
    providerName: String,
    flow: LoginFlow.DeviceCode,
    onOpenPage: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GaugeTheme.colors
    val context = LocalContext.current
    val now by rememberTickingNow()
    val remaining = ((flow.expiresAtMillis - now) / MILLIS_PER_SECOND).coerceAtLeast(0)

    OAuthDialogFrame(
        title = stringResource(R.string.onboarding_device_title),
        body = stringResource(R.string.onboarding_device_body, providerName)
    ) {
        // 碼:大、等寬數字、可選取複製。8~9 個字元在約 256dp 內放得下
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(colors.bgBase)
                .border(1.dp, colors.divider, RoundedCornerShape(18.dp))
                .padding(vertical = 18.dp, horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            SelectionContainer {
                Text(
                    text = flow.userCode,
                    style = GaugeTheme.typography.metric.copy(letterSpacing = 2.sp),
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        SelectionContainer {
            Text(
                text = flow.verificationUrl,
                style = GaugeTheme.typography.micro,
                color = colors.textSecondary,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        }
        Spacer(Modifier.height(16.dp))
        PillButton(
            text = stringResource(R.string.onboarding_device_open),
            onClick = onOpenPage,
            icon = GaugeIcons.External,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        GhostButton(
            text = stringResource(R.string.onboarding_device_copy),
            onClick = { copyToClipboard(context, flow.userCode) },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(14.dp))
        // 安靜的等待狀態:一個小轉圈 + 剩餘時間,不搶上面的碼
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spinner()
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.onboarding_device_waiting, formatRemaining(remaining)),
                style = GaugeTheme.typography.micro,
                color = colors.textSecondary
            )
        }
        Spacer(Modifier.height(14.dp))
        GhostButton(
            text = stringResource(R.string.onboarding_login_close),
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun DeviceCodeFailed(
    flow: LoginFlow.DeviceCode,
    onRetry: () -> Unit,
    onFallback: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val colors = GaugeTheme.colors
    val title = stringResource(
        when (flow.failure) {
            DeviceCodeFailure.EXPIRED -> R.string.onboarding_device_expired_title
            DeviceCodeFailure.DENIED -> R.string.onboarding_device_denied_title
            else -> R.string.onboarding_device_failed_title
        }
    )
    val body = stringResource(
        when (flow.failure) {
            DeviceCodeFailure.EXPIRED -> R.string.onboarding_device_expired_body
            DeviceCodeFailure.DENIED -> R.string.onboarding_device_denied_body
            else -> R.string.onboarding_device_failed_body
        }
    )
    OAuthDialogFrame(title = title, body = body) {
        // 對方的原話。錯誤原話是唯一的線索,所以一定要看得見、選得起來
        flow.detail?.let { detail ->
            SelectionContainer {
                Text(
                    text = detail,
                    style = GaugeTheme.typography.micro,
                    color = colors.critical,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(14.dp))
        }
        PillButton(
            text = stringResource(R.string.onboarding_device_retry),
            onClick = onRetry,
            icon = GaugeIcons.Refresh,
            modifier = Modifier.fillMaxWidth()
        )
        if (onFallback != null) {
            Spacer(Modifier.height(8.dp))
            GhostButton(
                text = stringResource(R.string.onboarding_device_use_browser),
                onClick = onFallback,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(8.dp))
        GhostButton(
            text = stringResource(R.string.onboarding_login_close),
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun Spinner() {
    CircularProgressIndicator(
        modifier = Modifier.size(14.dp),
        strokeWidth = 1.5.dp,
        color = GaugeTheme.colors.textSecondary
    )
}

/** 每秒推一次現在時間,倒數才會動。離開組合就停。 */
@Composable
private fun rememberTickingNow(): State<Long> =
    produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(MILLIS_PER_SECOND)
        }
    }

private fun formatRemaining(seconds: Long): String =
    "%d:%02d".format(seconds / SECONDS_PER_MINUTE, seconds % SECONDS_PER_MINUTE)

private fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("code", text))
}

private const val MILLIS_PER_SECOND = 1_000L
private const val SECONDS_PER_MINUTE = 60L

/** 兩個對話框共用的殼:標題、說明、隱私註腳。 */
@Composable
private fun OAuthDialogFrame(
    title: String,
    body: String,
    content: @Composable () -> Unit
) {
    val colors = GaugeTheme.colors
    // 對話框後面沒有環境光,半透明玻璃會直接透出下層畫面而讀不清楚,所以用實色 bgElevated
    val shape = RoundedCornerShape(26.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.bgElevated)
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
    ) {
        Column(Modifier.padding(22.dp)) {
            Text(text = title, style = GaugeTheme.typography.body, color = colors.textPrimary)
            Spacer(Modifier.height(8.dp))
            Text(text = body, style = GaugeTheme.typography.micro, color = colors.textSecondary)
            Spacer(Modifier.height(16.dp))
            content()
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.onboarding_login_privacy),
                style = GaugeTheme.typography.micro,
                color = colors.textTertiary
            )
        }
    }
}
