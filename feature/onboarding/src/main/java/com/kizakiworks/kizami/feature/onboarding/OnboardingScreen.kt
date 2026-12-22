package com.kizakiworks.kizami.feature.onboarding

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.kizakiworks.kizami.core.designsystem.component.BrandDot
import com.kizakiworks.kizami.core.designsystem.component.GaugeIcons
import com.kizakiworks.kizami.core.designsystem.component.GaugeSurface
import com.kizakiworks.kizami.core.designsystem.component.GhostButton
import com.kizakiworks.kizami.core.designsystem.component.IconTapTarget
import com.kizakiworks.kizami.core.designsystem.component.Overline
import com.kizakiworks.kizami.core.designsystem.component.PillButton
import com.kizakiworks.kizami.core.designsystem.component.fadeUnderStatusBar
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.model.CredentialFieldType
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.SourceTier

@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    onValueChange: (String, String) -> Unit,
    onConnect: () -> Unit,
    onStartLogin: () -> Unit,
    onManualCode: (String) -> Unit,
    onTabLaunched: () -> Unit,
    onBrowserUnavailable: () -> Unit,
    onSwitchToPaste: () -> Unit,
    onCancelLogin: () -> Unit,
    onUseManual: () -> Unit,
    onDisconnect: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val brand = ProviderCatalog.brand(state.provider)

    Box(modifier.fillMaxSize()) {
        OnboardingContent(
            state = state,
            onValueChange = onValueChange,
            onConnect = onConnect,
            onStartLogin = onStartLogin,
            onUseManual = onUseManual,
            onDisconnect = onDisconnect,
            onBack = onBack
        )

        // device code 沒有 redirect,瀏覽器不會問「要不要回 Kizami」:token 一到手就自己回前景
        var waitedForDeviceCode by remember { mutableStateOf(false) }
        LaunchedEffect(state.login, state.status) {
            if (state.login is LoginFlow.DeviceCode) waitedForDeviceCode = true
            if (waitedForDeviceCode && state.login == null && state.status == ConnectStatus.Testing) {
                waitedForDeviceCode = false
                bringAppToFront(context)
            }
        }
        // 授權期間人在瀏覽器裡,要擋住系統把背景的我們凍結
        val awaitingBrowser = state.login is LoginFlow.Loopback ||
            state.login is LoginFlow.PasteCode ||
            state.login is LoginFlow.DeviceCode
        // 授權碼收到後還要換 token,那幾秒人可能仍在瀏覽器
        if (awaitingBrowser || (state.usesOAuth && state.status == ConnectStatus.Testing)) KeepAliveWhileSigningIn()

        when (val flow = state.login) {
            null -> Unit

            is LoginFlow.Loopback -> {
                LaunchLoginTabOnce(flow.authorizeUrl, flow.tabLaunched, onTabLaunched, onBrowserUnavailable)
                OAuthWaitingDialog(
                    providerName = brand.displayName,
                    onReopen = { launchLoginTab(context, flow.authorizeUrl) },
                    onDismiss = onCancelLogin,
                    onSwitchFlow = onSwitchToPaste.takeIf { flow.canSwitchToPaste || flow.canUseDeviceCode },
                    switchLabel = if (flow.canUseDeviceCode) {
                        R.string.onboarding_oauth_use_device
                    } else {
                        R.string.onboarding_oauth_use_paste
                    }
                )
            }

            is LoginFlow.DeviceCode -> {
                // 網址已經帶著代碼(xAI)時沒有東西要先給使用者抄,直接開確認頁,少按一下。
                // OpenAI 的頁面要手動輸入,得先讓他看見代碼,所以不自動開
                val prefilled = flow.phase == DeviceCodePhase.WAITING && flow.openUrl != flow.verificationUrl
                if (prefilled) {
                    LaunchLoginTabOnce(flow.openUrl, flow.tabLaunched, onTabLaunched, onBrowserUnavailable)
                }
                OAuthDeviceCodeDialog(
                    providerName = brand.displayName,
                    flow = flow,
                    onOpenPage = { if (!launchLoginTab(context, flow.openUrl)) onBrowserUnavailable() },
                    // 「再試一次」= 重按登入;「改用瀏覽器登入」重用既有的換流程回呼
                    onRetry = onStartLogin,
                    onFallback = onSwitchToPaste.takeIf { flow.canFallback },
                    onDismiss = onCancelLogin
                )
            }

            is LoginFlow.PasteCode -> {
                LaunchLoginTabOnce(flow.authorizeUrl, flow.tabLaunched, onTabLaunched, onBrowserUnavailable)
                OAuthPasteDialog(
                    providerName = brand.displayName,
                    onSubmit = onManualCode,
                    onReopen = { launchLoginTab(context, flow.authorizeUrl) },
                    onDismiss = onCancelLogin
                )
            }
        }
    }
}

/** 只開一次瀏覽器。轉螢幕重組時靠 `alreadyLaunched` 擋住,不會再開。 */
@Composable
private fun LaunchLoginTabOnce(
    url: String,
    alreadyLaunched: Boolean,
    onLaunched: () -> Unit,
    onUnavailable: () -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(url, alreadyLaunched) {
        if (!alreadyLaunched) {
            if (launchLoginTab(context, url)) onLaunched() else onUnavailable()
        }
    }
}

@Composable
private fun OnboardingContent(
    state: OnboardingUiState,
    onValueChange: (String, String) -> Unit,
    onConnect: () -> Unit,
    onStartLogin: () -> Unit,
    onUseManual: () -> Unit,
    onDisconnect: () -> Unit,
    onBack: () -> Unit
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val context = LocalContext.current
    val brand = ProviderCatalog.brand(state.provider)
    val spec = state.spec
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Column(
        modifier = Modifier
            .fillMaxSize()
            // 一定要在 verticalScroll 前面:縮小的要是可視範圍,正在打字的欄位才會自動捲到鍵盤上方
            .imePadding()
            // 這頁上邊距是 0,所以淡出要在狀態列範圍內就結束
            .fadeUnderStatusBar(statusBar, start = (-10).dp, end = 0.dp)
            .verticalScroll(rememberScrollState())
            .padding(
                top = statusBar,
                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 28.dp
            )
            .padding(horizontal = 20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTapTarget(
                icon = GaugeIcons.ArrowLeft,
                contentDescription = stringResource(R.string.onboarding_back),
                onClick = onBack,
                modifier = Modifier.padding(start = 0.dp)
            )
        }

        Spacer(Modifier.height(8.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            BrandDot(Color(brand.dotColor), size = 7.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.onboarding_connect_title, brand.displayName),
                style = typography.metric,
                color = colors.textPrimary
            )
        }

        Spacer(Modifier.height(10.dp))

        val blocked = ProviderCatalog.isPolicyBlocked(brand.id)
        Text(
            text = if (blocked) stringResource(R.string.onboarding_blocked) else tierBlurb(state.tier, spec != null),
            style = typography.body,
            color = colors.textSecondary
        )

        Spacer(Modifier.height(24.dp))

        if (blocked) {
            if (state.alreadyConnected) {
                GhostButton(
                    text = stringResource(R.string.onboarding_disconnect),
                    onClick = onDisconnect,
                    tint = colors.critical,
                    icon = GaugeIcons.Close
                )
            }
            return@Column
        }

        if (spec == null) {
            NoChannelBlock(brand.usagePageUrl, onUseManual)
            return@Column
        }

        // 風險揭露放在表單**上面**。放下面等於沒放
        spec.riskNoticeKey?.let { key ->
            RiskNotice(text = riskText(key))
            Spacer(Modifier.height(18.dp))
        }

        Overline(stringResource(R.string.onboarding_how_to))
        Spacer(Modifier.height(8.dp))
        GaugeSurface(Modifier.fillMaxWidth()) {
            Text(
                text = instructionText(spec.instructionsKey),
                style = typography.body,
                color = colors.textSecondary,
                modifier = Modifier.padding(18.dp)
            )
        }

        if (spec.helpUrl != null) {
            Spacer(Modifier.height(10.dp))
            GhostButton(
                text = stringResource(R.string.onboarding_open_page),
                icon = GaugeIcons.External,
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(spec.helpUrl)))
                    }
                }
            )
        }

        Spacer(Modifier.height(24.dp))

        if (!state.usesOAuth) {
            spec.fields.forEach { field ->
                CredentialInput(
                    label = fieldLabel(field.labelKey),
                    hint = field.hint.orEmpty(),
                    value = state.values[field.key].orEmpty(),
                    secret = field.type == CredentialFieldType.SECRET,
                    onValueChange = { onValueChange(field.key, it) }
                )
                Spacer(Modifier.height(14.dp))
            }
        }

        StatusLine(state.status)

        // 對方實際說了什麼。顯示出來,使用者手上才有東西可以回報
        state.detail?.takeIf { state.status is ConnectStatus.Failed }?.let { detail ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = detail,
                style = typography.micro,
                color = colors.textTertiary
            )
        }

        Spacer(Modifier.height(18.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton(
                text = stringResource(
                    when {
                        state.status == ConnectStatus.Testing -> R.string.onboarding_testing
                        state.usesOAuth -> R.string.onboarding_sign_in
                        else -> R.string.onboarding_connect
                    }
                ),
                onClick = if (state.usesOAuth) onStartLogin else onConnect,
                enabled = state.canSubmit,
                icon = GaugeIcons.Link
            )
            // 「改用手動記錄」拿掉了:有自動管道的家不該提供一條
            // 會產生第二個、而且跟機器抓的互相矛盾的數字的路。沒有管道的家走
            // NoChannelBlock,那條還在
        }

        if (state.alreadyConnected) {
            Spacer(Modifier.height(16.dp))
            GhostButton(
                text = stringResource(R.string.onboarding_disconnect),
                onClick = onDisconnect,
                tint = colors.critical,
                icon = GaugeIcons.Close
            )
        }

        Spacer(Modifier.height(28.dp))

        Text(
            text = stringResource(R.string.onboarding_storage_note),
            style = typography.micro,
            color = colors.textTertiary
        )
    }
}

@Composable
private fun RiskNotice(text: String) {
    val colors = GaugeTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.warn.copy(alpha = 0.08f))
            .padding(16.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(GaugeIcons.Alert, null, Modifier.size(16.dp), tint = colors.warn)
        Spacer(Modifier.width(12.dp))
        Text(text, style = GaugeTheme.typography.micro, color = colors.warn.copy(alpha = 0.92f))
    }
}

@Composable
private fun CredentialInput(
    label: String,
    hint: String,
    value: String,
    secret: Boolean,
    onValueChange: (String) -> Unit
) {
    val colors = GaugeTheme.colors
    Column {
        Overline(label)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = {
                Text(hint, style = GaugeTheme.typography.body, color = colors.textTertiary)
            },
            textStyle = GaugeTheme.typography.body,
            shape = RoundedCornerShape(14.dp),
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = colors.textPrimary,
                unfocusedTextColor = colors.textPrimary,
                focusedContainerColor = colors.bgElevated,
                unfocusedContainerColor = colors.bgElevated,
                focusedBorderColor = colors.accent.copy(alpha = 0.5f),
                unfocusedBorderColor = colors.divider,
                cursorColor = colors.accent
            )
        )
    }
}

@Composable
private fun StatusLine(status: ConnectStatus) {
    val colors = GaugeTheme.colors
    when (status) {
        ConnectStatus.Idle, ConnectStatus.Testing -> Unit

        ConnectStatus.Connected -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(GaugeIcons.Check, null, Modifier.size(15.dp), tint = colors.ok)
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.onboarding_connected),
                style = GaugeTheme.typography.micro,
                color = colors.ok
            )
        }

        is ConnectStatus.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(GaugeIcons.Alert, null, Modifier.size(15.dp), tint = colors.critical)
            Spacer(Modifier.width(8.dp))
            Text(
                text = errorText(status.errorKey),
                style = GaugeTheme.typography.micro,
                color = colors.critical
            )
        }
    }
}

@Composable
private fun NoChannelBlock(usageUrl: String?, onUseManual: () -> Unit) {
    val colors = GaugeTheme.colors
    val context = LocalContext.current

    Column {
        GaugeSurface(Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.onboarding_no_channel),
                style = GaugeTheme.typography.body,
                color = colors.textSecondary,
                modifier = Modifier.padding(18.dp)
            )
        }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(
                text = stringResource(R.string.onboarding_track_manually),
                onClick = onUseManual,
                icon = GaugeIcons.Plus
            )
            if (usageUrl != null) {
                GhostButton(
                    text = stringResource(R.string.onboarding_open_page),
                    icon = GaugeIcons.External,
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(usageUrl)))
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun tierBlurb(tier: SourceTier, hasConnector: Boolean): String = when {
    !hasConnector -> stringResource(R.string.onboarding_tier_manual)
    tier == SourceTier.OFFICIAL -> stringResource(R.string.onboarding_tier_official)
    else -> stringResource(R.string.onboarding_tier_semi)
}

@Composable
private fun instructionText(key: String): String = stringResource(
    when (key) {
        "claude_instructions" -> R.string.onboarding_claude_instructions
        "grok_instructions" -> R.string.onboarding_grok_instructions
        "codex_instructions" -> R.string.onboarding_codex_instructions
        "gemini_instructions" -> R.string.onboarding_gemini_instructions
        "opencodego_instructions" -> R.string.onboarding_opencodego_instructions
        else -> R.string.onboarding_manual_instructions
    }
)

@Composable
private fun riskText(key: String): String = stringResource(
    when (key) {
        "claude_risk" -> R.string.onboarding_claude_risk
        "gemini_risk" -> R.string.onboarding_gemini_risk
        "grok_risk" -> R.string.onboarding_grok_risk
        "codex_risk" -> R.string.onboarding_codex_risk
        "opencodego_risk" -> R.string.onboarding_opencodego_risk
        else -> R.string.onboarding_generic_risk
    }
)

@Composable
private fun fieldLabel(key: String): String = stringResource(
    when (key) {
        else -> R.string.onboarding_field_api_key
    }
)

@Composable
private fun errorText(key: String): String = stringResource(
    when (key) {
        "auth_expired" -> R.string.onboarding_error_auth
        "rate_limited" -> R.string.onboarding_error_rate_limited
        "endpoint_changed" -> R.string.onboarding_error_endpoint
        "network_error" -> R.string.onboarding_error_network
        "oauth_denied" -> R.string.onboarding_error_oauth_denied
        "oauth_changed" -> R.string.onboarding_error_oauth_changed
        "no_browser" -> R.string.onboarding_error_no_browser
        "port_busy" -> R.string.onboarding_error_port_busy
        else -> R.string.onboarding_error_generic
    }
)
