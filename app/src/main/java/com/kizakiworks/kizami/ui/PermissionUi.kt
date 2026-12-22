package com.kizakiworks.kizami.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kizakiworks.kizami.R
import com.kizakiworks.kizami.core.datastore.GaugeSettings
import com.kizakiworks.kizami.core.designsystem.component.GaugeIcons
import com.kizakiworks.kizami.core.designsystem.component.GaugeSurface
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme

/** 這個 app 能正常運作所需的兩項系統設定,真實偵測到的狀態。 */
data class PermissionState(val notifications: Boolean, val battery: Boolean) {
    val allGranted: Boolean get() = notifications && battery
}

/**
 * 權限偵測與跳轉。
 *
 * **電池那項只打開系統的「電池最佳化」清單,不申請 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`**:
 * 那個權限 Google Play 審核會管,上架可能被卡住;清單畫面不需要任何權限,使用者自己選「不限制」即可。
 */
object PermissionStatus {

    fun notificationsEnabled(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun batteryUnrestricted(context: Context): Boolean =
        context.getSystemService<PowerManager>()?.isIgnoringBatteryOptimizations(context.packageName) == true

    fun read(context: Context) = PermissionState(notificationsEnabled(context), batteryUnrestricted(context))

    fun openNotificationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { openAppDetails(context) }
    }

    /** 手機品牌。中國品牌的系統還會另外管「自動啟動 / 背景活動」,Android 本身偵測不到它們的狀態。 */
    enum class Oem { HONOR, XIAOMI, OPPO_ONEPLUS, VIVO, SAMSUNG, OTHER }

    fun oem(): Oem {
        val maker = Build.MANUFACTURER.lowercase()
        return when {
            "honor" in maker -> Oem.HONOR
            "xiaomi" in maker || "redmi" in maker || "poco" in maker -> Oem.XIAOMI
            "oppo" in maker || "oneplus" in maker || "realme" in maker -> Oem.OPPO_ONEPLUS
            "vivo" in maker || "iqoo" in maker -> Oem.VIVO
            "samsung" in maker -> Oem.SAMSUNG
            else -> Oem.OTHER
        }
    }

    /** 需要額外提示「自動啟動 / 背景活動」的品牌。 */
    fun needsVendorBackgroundStep(): Boolean = oem() != Oem.OTHER && oem() != Oem.SAMSUNG

    /**
     * 打開該品牌的「啟動管理」頁。各家的頁面名稱不一、版本間也會變,所以依序嘗試,
     * 全部失敗就退到 app 的系統資訊頁(那裡一定開得起來,使用者可以從「電池」「權限」進去)。
     */
    fun openVendorBackgroundSettings(context: Context) {
        val candidates: List<Pair<String, String>> = when (oem()) {
            Oem.HONOR -> listOf(
                "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                // 早期榮耀還沒獨立時的系統管家沿用這個套件名,拿掉的話舊機的按鈕會跳不到啟動管理
                "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity"
            )
            Oem.XIAOMI -> listOf(
                "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity"
            )
            Oem.OPPO_ONEPLUS -> listOf(
                "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
                "com.oplus.battery" to "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"
            )
            Oem.VIVO -> listOf(
                "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"
            )
            else -> emptyList()
        }
        for ((pkg, cls) in candidates) {
            val intent = Intent().setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
        openAppDetails(context)
    }

    fun openBatterySettings(context: Context) {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { openAppDetails(context) }
    }

    fun openAppDetails(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}

/** 目前的權限狀態。每次回到畫面(ON_RESUME)重讀一次:使用者去系統設定改完回來,狀態要馬上更新。 */
@Composable
fun rememberPermissionState(): State<PermissionState> {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val state = remember { mutableStateOf(PermissionStatus.read(context)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) state.value = PermissionStatus.read(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return state
}

/**
 * 「允許通知」的動作。Android 13+ 先跳系統對話框;使用者拒絕(或系統已不再顯示對話框)就改開
 * app 的通知設定頁。13 以前通知預設是開的,被關掉只能去設定頁。
 */
@Composable
fun rememberNotificationRequester(state: State<PermissionState>): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) PermissionStatus.openNotificationSettings(context)
    }
    return {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !state.value.notifications) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            PermissionStatus.openNotificationSettings(context)
        }
    }
}

private const val SNOOZE_MILLIS = 24L * 60 * 60 * 1000

/**
 * 使用中權限被關掉就跳彈窗要求重新開啟。一次只跳一個(通知優先);「稍後再說」24 小時內不再提。
 * 只在真的需要時問:通知類型全關就不管通知;自動同步關閉就不管背景執行。
 */
@Composable
fun PermissionGuard(
    settings: GaugeSettings,
    onSnoozeNotifications: (untilMillis: Long) -> Unit,
    onSnoozeBattery: (untilMillis: Long) -> Unit
) {
    if (!settings.tourSeen) return
    val context = LocalContext.current
    val holder = rememberPermissionState()
    val state = holder.value
    val now = System.currentTimeMillis()

    val wantsNotifications = settings.notifyThreshold80 ||
        settings.notifyThreshold95 ||
        settings.notifyReset ||
        settings.notifyBilling
    val requestNotifications = rememberNotificationRequester(holder)

    when {
        wantsNotifications && !state.notifications && now >= settings.notificationNagAfter ->
            PermissionDialog(
                icon = GaugeIcons.BellOff,
                title = stringResource(R.string.perm_dialog_notif_title),
                body = stringResource(R.string.perm_dialog_notif_body),
                primary = stringResource(R.string.perm_dialog_notif_action),
                hint = stringResource(R.string.perm_dialog_snooze_hint),
                onPrimary = requestNotifications,
                onLater = { onSnoozeNotifications(now + SNOOZE_MILLIS) }
            )

        settings.autoSync && !state.battery && now >= settings.batteryNagAfter ->
            PermissionDialog(
                icon = GaugeIcons.BatteryWarning,
                title = stringResource(R.string.perm_dialog_battery_title),
                body = stringResource(R.string.perm_dialog_battery_body),
                primary = stringResource(R.string.perm_dialog_battery_action),
                hint = stringResource(R.string.perm_dialog_battery_hint),
                onPrimary = { PermissionStatus.openBatterySettings(context) },
                onLater = { onSnoozeBattery(now + SNOOZE_MILLIS) }
            )
    }
}

@Composable
private fun PermissionDialog(
    icon: ImageVector,
    title: String,
    body: String,
    primary: String,
    hint: String,
    onPrimary: () -> Unit,
    onLater: () -> Unit
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    Dialog(onDismissRequest = onLater) {
        // 彈窗底板一定要不透明:用半透明玻璃的話,後面的儀表板會透出來跟文字疊在一起
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(32.dp))
                .background(Color(0xFF181A21))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(32.dp))
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    Modifier.size(60.dp).clip(CircleShape).background(colors.warn.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(30.dp), tint = colors.warn)
                }
                Spacer(Modifier.height(18.dp))
                Text(title, style = typography.title, color = colors.textPrimary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(10.dp))
                Text(body, style = typography.body, color = colors.textSecondary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(22.dp))
                OutlinedActionButton(primary, onPrimary, Modifier.fillMaxWidth())
                Text(
                    stringResource(R.string.perm_dialog_later),
                    style = typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.textSecondary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onLater)
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                )
                Text(hint, style = typography.caption, color = colors.textTertiary, textAlign = TextAlign.Center)
            }
        }
    }
}

/** 彈窗與導覽共用的按鈕:平的淡底 + 清楚的 1.5dp 邊(不用霧面漸層)。 */
@Composable
fun OutlinedActionButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val alpha = if (enabled) 1f else 0.4f
    Box(
        modifier
            .height(52.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.05f * alpha))
            .border(1.5.dp, Color.White.copy(alpha = 0.55f * alpha), CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = GaugeTheme.typography.bodyMedium.copy(fontWeight = FontWeight.ExtraBold),
            color = GaugeTheme.colors.textPrimary.copy(alpha = alpha)
        )
    }
}

/** 品牌專屬的「自動啟動 / 背景活動」提醒卡。沒有「已開啟」狀態(系統讀不到),所以永遠只給按鈕與步驟。 */
@Composable
private fun VendorBackgroundCard(oem: PermissionStatus.Oem) {
    val context = LocalContext.current
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val steps = stringResource(
        when (oem) {
            PermissionStatus.Oem.HONOR -> R.string.perm_vendor_steps_honor
            PermissionStatus.Oem.XIAOMI -> R.string.perm_vendor_steps_xiaomi
            PermissionStatus.Oem.OPPO_ONEPLUS -> R.string.perm_vendor_steps_oppo
            else -> R.string.perm_vendor_steps_generic
        }
    )
    GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(18.dp)) {
            Text(
                stringResource(R.string.perm_vendor_title),
                style = typography.bodyMedium.copy(fontSize = 20.sp),
                color = colors.textPrimary
            )
            Text(
                steps,
                style = typography.caption,
                color = colors.textSecondary,
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(Modifier.height(14.dp))
            OutlinedActionButton(
                stringResource(R.string.perm_vendor_action),
                { PermissionStatus.openVendorBackgroundSettings(context) },
                Modifier.fillMaxWidth().height(44.dp)
            )
        }
    }
}

/** 導覽第五頁用的一列:圖示、標題、說明、目前狀態、(未開啟時的)按鈕。 */
@Composable
fun PermissionRow(
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    extra: String? = null
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val tint = if (granted) colors.ok else colors.warn
    GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(26.dp), tint = tint)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = typography.bodyMedium.copy(fontSize = 20.sp), color = colors.textPrimary)
                    Text(description, style = typography.caption, color = colors.textSecondary)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(if (granted) R.string.perm_status_on else R.string.perm_status_off),
                style = typography.caption.copy(fontWeight = FontWeight.ExtraBold),
                color = tint,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.18f))
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            )
            if (!granted) {
                extra?.let {
                    Text(
                        it,
                        style = typography.caption,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
                Spacer(Modifier.height(14.dp))
                OutlinedActionButton(actionLabel, onAction, Modifier.fillMaxWidth().height(44.dp))
            }
        }
    }
}

@Composable
fun PermissionPage(state: PermissionState, onRequestNotifications: () -> Unit) {
    val context = LocalContext.current
    val colors = GaugeTheme.colors
    Text(
        stringResource(R.string.perm_page_title),
        style = GaugeTheme.typography.screenTitle,
        color = colors.textPrimary,
        modifier = Modifier.padding(top = 12.dp)
    )
    Text(
        stringResource(R.string.perm_page_body),
        style = GaugeTheme.typography.body,
        color = colors.textSecondary,
        modifier = Modifier.padding(top = 10.dp)
    )
    Spacer(Modifier.height(20.dp))
    val oem = remember { PermissionStatus.oem() }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PermissionRow(
            icon = GaugeIcons.Bell,
            title = stringResource(R.string.perm_notif_title),
            description = stringResource(R.string.perm_notif_desc),
            granted = state.notifications,
            actionLabel = stringResource(R.string.perm_notif_action),
            onAction = onRequestNotifications
        )
        PermissionRow(
            icon = GaugeIcons.Battery,
            title = stringResource(R.string.perm_battery_title),
            description = stringResource(R.string.perm_battery_desc),
            granted = state.battery,
            actionLabel = stringResource(R.string.perm_battery_action),
            onAction = { PermissionStatus.openBatterySettings(context) },
            extra = null
        )
        // 中國品牌手機另外管「自動啟動 / 背景活動」。這個狀態讀不到,所以不當關卡,只提醒使用者去設定
        if (PermissionStatus.needsVendorBackgroundStep()) {
            VendorBackgroundCard(oem)
        }
    }
    Text(
        stringResource(R.string.perm_page_footer),
        style = GaugeTheme.typography.caption,
        color = colors.textTertiary,
        modifier = Modifier.padding(top = 14.dp)
    )
}
