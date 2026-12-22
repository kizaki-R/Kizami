package com.kizakiworks.kizami.feature.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.kizakiworks.kizami.core.data.BackupRepository
import com.kizakiworks.kizami.core.datastore.AppLanguage
import com.kizakiworks.kizami.core.datastore.SyncInterval
import com.kizakiworks.kizami.core.datastore.ThemeMode
import com.kizakiworks.kizami.core.designsystem.component.BrandDot
import com.kizakiworks.kizami.core.designsystem.component.GaugeIcons
import com.kizakiworks.kizami.core.designsystem.component.GaugeRow
import com.kizakiworks.kizami.core.designsystem.component.GaugeSurface
import com.kizakiworks.kizami.core.designsystem.component.GhostButton
import com.kizakiworks.kizami.core.designsystem.component.GlassSwitch
import com.kizakiworks.kizami.core.designsystem.component.HairlineDivider
import com.kizakiworks.kizami.core.designsystem.component.Overline
import com.kizakiworks.kizami.core.designsystem.component.PillSegmented
import com.kizakiworks.kizami.core.designsystem.component.Tag
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.RingMetric
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.model.UsageDisplay

/** 三個分頁共用的水平溝寬,只由 LazyColumn 的 contentPadding 給,卡片內部不再各自補。 */
private val Gutter = 16.dp

/**
 * GaugeRow 的 leading 圖示是 17dp。Provider 列的品牌點放進同寬的方框,
 * 兩張卡的標題才會落在同一條垂直線上,而不是差幾 dp 的那種「看得出來但說不上來」。
 */
private val LeadingSlot = 17.dp

/** 觸控目標。和 IconTapTarget 的 48dp 同一個理由,不因為圖示小就跟著縮。 */
private val TapTarget = 48.dp

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onToggleProvider: (ProviderId, Boolean) -> Unit,
    onMoveProvider: (ProviderId, Int) -> Unit,
    onOpenProviderSetup: (ProviderId) -> Unit,
    language: AppLanguage,
    onSetLanguage: (AppLanguage) -> Unit,
    onReplayTour: () -> Unit,
    onSetAutoSync: (Boolean) -> Unit,
    onSetRingMetric: (RingMetric) -> Unit,
    onSetInterval: (SyncInterval) -> Unit,
    onSetUsageDisplay: (UsageDisplay) -> Unit,
    onSetWifiOnly: (Boolean) -> Unit,
    onSetKeepAlive: (Boolean) -> Unit,
    onSetTheme: (ThemeMode) -> Unit,
    onSetNotify80: (Boolean) -> Unit,
    onSetNotify95: (Boolean) -> Unit,
    onSetNotifyReset: (Boolean) -> Unit,
    onSetNotifyBilling: (Boolean) -> Unit,
    onExport: (Uri) -> Unit,
    onImport: (Uri) -> Unit,
    onClearData: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    val colors = GaugeTheme.colors
    val statusInset = WindowInsets.statusBars.asPaddingValues()

    // 排序是一個「模式」而不是每列都掛的常駐控制項:見 ProviderSettingItem 的說明
    var reordering by rememberSaveable { mutableStateOf(false) }
    var confirmingClear by rememberSaveable { mutableStateOf(false) }

    if (confirmingClear) {
        ConfirmDialog(
            title = stringResource(R.string.settings_clear_confirm_title),
            body = stringResource(R.string.settings_clear_confirm_body),
            confirm = stringResource(R.string.settings_clear_confirm_action),
            cancel = stringResource(R.string.settings_cancel),
            onConfirm = {
                confirmingClear = false
                onClearData()
            },
            onDismiss = { confirmingClear = false }
        )
    }

    // SAF:檔案由使用者決定放哪,app 不碰任何它沒被指定的路徑
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let(onExport) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onImport) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Gutter,
            end = Gutter,
            top = statusInset.calculateTopPadding() + 20.dp,
            bottom = contentPadding.calculateBottomPadding() + 28.dp
        ),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        item(key = "title") {
            Text(
                text = stringResource(R.string.settings_title),
                style = GaugeTheme.typography.screenTitle,
                color = colors.textPrimary,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }

        item(key = "providers") {
            SettingsSection(stringResource(R.string.settings_section_providers)) {
                state.providers.forEachIndexed { index, row ->
                    ProviderSettingItem(
                        row = row,
                        reordering = reordering,
                        isFirst = index == 0,
                        isLast = index == state.providers.lastIndex,
                        onToggle = { onToggleProvider(row.provider, it) },
                        onMove = { onMoveProvider(row.provider, it) },
                        onOpen = { onOpenProviderSetup(row.provider) }
                    )
                    if (index != state.providers.lastIndex) HairlineDivider()
                }
                // 只有一家 provider 就沒有順序可言,不必給一個按了也不會變的入口
                if (state.providers.size > 1) {
                    HairlineDivider()
                    ReorderToggleRow(reordering) { reordering = !reordering }
                }
            }
        }

        item(key = "general") {
            SettingsSection(stringResource(R.string.settings_section_general)) {
                LanguagePicker(language, onSetLanguage)
                HairlineDivider()
                SwitchRow(
                    title = stringResource(R.string.settings_auto_sync),
                    subtitle = stringResource(R.string.settings_auto_sync_hint),
                    checked = state.settings.autoSync,
                    onCheckedChange = onSetAutoSync
                )
                // 關掉自動同步時頻率沒有意義,整塊收起來,免得看起來還能調
                if (state.settings.autoSync) {
                    HairlineDivider()
                    IntervalPicker(state.settings.syncInterval, onSetInterval)
                }
                HairlineDivider()
                UsageDisplayPicker(state.settings.usageDisplay, onSetUsageDisplay)
                HairlineDivider()
                RingMetricPicker(state.settings.ringMetric, onSetRingMetric)
                HairlineDivider()
                SwitchRow(
                    title = stringResource(R.string.settings_wifi_only),
                    subtitle = stringResource(R.string.settings_wifi_only_hint),
                    checked = state.settings.wifiOnly,
                    onCheckedChange = onSetWifiOnly
                )
                HairlineDivider()
                SwitchRow(
                    title = stringResource(R.string.settings_keep_alive),
                    subtitle = stringResource(R.string.settings_keep_alive_hint),
                    checked = state.settings.keepAliveService,
                    onCheckedChange = onSetKeepAlive
                )
                HairlineDivider()
                // 「外觀」本來為了一個開關獨佔一組 Overline + 卡片。同步頻率、僅 Wi-Fi、環境光
                // 都是「這個 app 怎麼運作」的偏好,收在同一張卡比塞進「通知」或「資料」誠實。
                // 「環境光」開 = OBSIDIAN、關 = MIDNIGHT(純黑)——跟舊的「純黑」開關方向相反。
                // ThemeMode 的名稱不能改,已存的設定才不用遷移
                SwitchRow(
                    title = stringResource(R.string.settings_amoled),
                    subtitle = stringResource(R.string.settings_amoled_hint),
                    checked = state.settings.theme == ThemeMode.OBSIDIAN,
                    onCheckedChange = { on -> onSetTheme(if (on) ThemeMode.OBSIDIAN else ThemeMode.MIDNIGHT) }
                )
            }
        }

        item(key = "notifications") {
            SettingsSection(stringResource(R.string.settings_section_notifications)) {
                SwitchRow(
                    title = stringResource(R.string.settings_notify_80),
                    checked = state.settings.notifyThreshold80,
                    onCheckedChange = onSetNotify80
                )
                HairlineDivider()
                SwitchRow(
                    title = stringResource(R.string.settings_notify_95),
                    checked = state.settings.notifyThreshold95,
                    onCheckedChange = onSetNotify95
                )
                HairlineDivider()
                SwitchRow(
                    title = stringResource(R.string.settings_notify_reset),
                    subtitle = stringResource(R.string.settings_notify_reset_hint),
                    checked = state.settings.notifyReset,
                    onCheckedChange = onSetNotifyReset
                )
                HairlineDivider()
                SwitchRow(
                    title = stringResource(R.string.settings_notify_billing),
                    subtitle = stringResource(R.string.settings_notify_billing_hint),
                    checked = state.settings.notifyBilling,
                    onCheckedChange = onSetNotifyBilling
                )
            }
        }

        item(key = "data") {
            SettingsSection(stringResource(R.string.settings_section_data)) {
                GaugeRow(
                    title = stringResource(R.string.settings_local_only),
                    subtitle = stringResource(R.string.settings_local_only_hint),
                    leading = {
                        IconTile(GaugeIcons.Lock, colors.ok)
                    }
                )
                HairlineDivider()
                GaugeRow(
                    title = stringResource(R.string.settings_export),
                    subtitle = stringResource(R.string.settings_export_hint),
                    leading = {
                        IconTile(GaugeIcons.ArrowUp, colors.textSecondary)
                    },
                    onClick = { exportLauncher.launch(BackupRepository.FILE_NAME) }
                )
                HairlineDivider()
                GaugeRow(
                    title = stringResource(R.string.settings_import),
                    subtitle = stringResource(R.string.settings_import_hint),
                    leading = {
                        IconTile(GaugeIcons.ArrowDown, colors.textSecondary)
                    },
                    onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                )
                HairlineDivider()
                GaugeRow(
                    title = stringResource(R.string.settings_clear_history),
                    subtitle = stringResource(R.string.settings_clear_history_hint),
                    leading = {
                        IconTile(GaugeIcons.Trash, colors.critical)
                    },
                    onClick = { confirmingClear = true }
                )
                // 匯出/匯入結果放在卡片最後一列。原本插在匯入與清除之間,訊息一出現
                // 下面的「清除用量歷史」就整列往下跳——手指已經在往那個位置移動時最傷。
                if (state.transfer != TransferStatus.NONE) {
                    HairlineDivider()
                    Text(
                        text = transferMessage(state),
                        style = GaugeTheme.typography.micro,
                        color = if (state.transfer == TransferStatus.FAILED) colors.critical else colors.ok,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)
                    )
                }
            }
        }

        item(key = "about") {
            val uriHandler = LocalUriHandler.current
            SettingsSection(stringResource(R.string.settings_section_about)) {
                GaugeRow(
                    title = stringResource(R.string.settings_replay_tour),
                    subtitle = stringResource(R.string.settings_replay_tour_hint),
                    onClick = onReplayTour
                )
                HairlineDivider()
                GaugeRow(
                    title = stringResource(R.string.settings_privacy),
                    subtitle = stringResource(R.string.settings_privacy_hint),
                    // 沒有瀏覽器的裝置會丟例外
                    onClick = { runCatching { uriHandler.openUri(PRIVACY_POLICY_URL) } }
                )
                HairlineDivider()
                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                    Text(
                        text = stringResource(R.string.settings_disclaimer),
                        style = GaugeTheme.typography.micro,
                        color = colors.textTertiary
                    )
                }
            }
        }
    }
}

/** 刪了就救不回來的動作先問一次。底板要不透明,半透明會讓後面的設定列透出來跟文字疊在一起。 */
@Composable
private fun ConfirmDialog(
    title: String,
    body: String,
    confirm: String,
    cancel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(32.dp))
                .background(Color(0xFF181A21))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(32.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(title, style = typography.title, color = colors.textPrimary)
            Text(body, style = typography.body, color = colors.textSecondary)
            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GhostButton(text = cancel, onClick = onDismiss, modifier = Modifier.weight(1f))
                GhostButton(text = confirm, onClick = onConfirm, modifier = Modifier.weight(1f), tint = colors.critical)
            }
        }
    }
}

/** Play 要求 app 內找得到隱私權政策;內容在公開 repo 的 PRIVACY.md。 */
private const val PRIVACY_POLICY_URL = "https://github.com/kizaki-R/Kizami/blob/main/PRIVACY.md"

@Composable
private fun transferMessage(state: SettingsUiState): String = when (state.transfer) {
    TransferStatus.EXPORTED -> stringResource(R.string.settings_export_done)
    TransferStatus.IMPORTED -> state.importedCounts?.let { (subs, snaps, manual) ->
        stringResource(R.string.settings_import_done, subs, snaps, manual)
    } ?: stringResource(R.string.settings_import_done, 0, 0, 0)
    TransferStatus.FAILED -> stringResource(R.string.settings_transfer_failed)
    TransferStatus.NONE -> ""
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit
) {
    Column {
        // 4dp 的內縮是 C 稿的段落標題縮排;卡片本身的左緣仍由 contentPadding 決定
        Overline(title, Modifier.padding(start = 4.dp, bottom = 8.dp))
        GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp)) {
            Column { content() }
        }
    }
}

/**
 * 一列 provider。排序控制不常駐在這裡,而是由卡片最後的「調整順序」切成一個模式:
 *
 * 之前這一列同時掛了四個可點的東西(整列開啟設定、上、下、開關),而上下箭頭只有 28dp。
 * 只要手指偏一點就會落在整列的點擊區,結果不是換順序而是被丟進 onboarding——
 * 錯的那一次代價遠大於對的那一次省下的時間。
 *
 * 改成模式之後任何時候都只有兩個目標:平常是「整列 + 開關」,排序時是「上 + 下」,
 * 而且排序模式下整列不可點,瞄準箭頭再也不可能誤觸導航。四家 provider 的清單短,
 * 進出模式一次就能把順序排完,不值得為此讓每一列都長期擠著四個控制項。
 */
@Composable
private fun ProviderSettingItem(
    row: ProviderSettingRow,
    reordering: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    onToggle: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
    onOpen: () -> Unit
) {
    val colors = GaugeTheme.colors
    val brand = ProviderCatalog.brand(row.provider)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (reordering) Modifier else Modifier.clickable(onClick = onOpen))
            // 和 GaugeRow 同一組 18/14:Provider 卡原本是 18/8/12/12,
            // 於是它的文字比其他每一張卡都高 2dp、右邊又多 10dp,整頁的節奏是散的
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(Modifier.size(LeadingSlot), contentAlignment = Alignment.Center) {
            val blocked = ProviderCatalog.isPolicyBlocked(row.provider)
            BrandDot(if (blocked) colors.textTertiary else Color(brand.dotColor), size = 9.dp)
        }

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    brand.displayName,
                    style = GaugeTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!row.hasAutomaticChannel && !ProviderCatalog.isPolicyBlocked(row.provider)) {
                    Spacer(Modifier.width(8.dp))
                    Tag(stringResource(R.string.settings_tag_manual_only))
                }
            }
            // 單行 + 省略號:排序模式的尾端比開關寬,文字欄會窄一截。放它換行的話,
            // 一進排序模式整張卡就會長高,那正是這次要修掉的那種抽動
            Text(
                text = statusLine(row),
                style = GaugeTheme.typography.caption.copy(fontWeight = FontWeight.SemiBold),
                color = when {
                    ProviderCatalog.isPolicyBlocked(row.provider) -> colors.textTertiary
                    row.state.killSwitched || row.state.isUnhealthy -> colors.critical
                    row.connected -> colors.textSecondary
                    else -> colors.textTertiary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // 兩個模式的尾端都是 48dp 高,切換模式時列高不變,卡片不會抽動
        if (reordering) {
            // 兩顆鈕之間不留額外間距:它們是一組控制項,被 14dp 推開就會讀成兩件事
            Row {
                ReorderButton(
                    icon = GaugeIcons.ArrowUp,
                    contentDescription = stringResource(R.string.settings_move_up),
                    enabled = !isFirst,
                    onClick = { onMove(-1) }
                )
                ReorderButton(
                    icon = GaugeIcons.ArrowDown,
                    contentDescription = stringResource(R.string.settings_move_down),
                    enabled = !isLast,
                    onClick = { onMove(1) }
                )
            }
        } else {
            // 整列已經是「開啟設定」的點擊區,所以開關不能併進整列語意;
            // 改成給開關自己一個 provider 名稱,讀屏才知道這顆是哪一家
            Box(Modifier.semantics(mergeDescendants = true) { contentDescription = brand.displayName }) {
                GlassSwitch(row.enabled, onToggle)
            }
        }
    }
}

/** 進出排序模式的那一列。用 GaugeRow 是為了拿到和其他每一列一樣的 49dp 可點高度。 */
@Composable
private fun ReorderToggleRow(reordering: Boolean, onToggle: () -> Unit) {
    val colors = GaugeTheme.colors
    GaugeRow(
        title = stringResource(
            if (reordering) R.string.settings_reorder_done else R.string.settings_reorder
        ),
        // 副標固定顯示:讓它跟著模式出現或消失,這一列就會在被按下的瞬間改變高度
        subtitle = stringResource(R.string.settings_reorder_hint),
        leading = {
            Icon(
                GaugeIcons.Sliders,
                null,
                Modifier.size(LeadingSlot),
                tint = if (reordering) colors.accent else colors.textTertiary
            )
        },
        onClick = onToggle
    )
}

@Composable
private fun statusLine(row: ProviderSettingRow): String = when {
    ProviderCatalog.isPolicyBlocked(row.provider) -> stringResource(R.string.settings_status_blocked)
    row.state.killSwitched -> stringResource(R.string.settings_status_endpoint_changed)
    row.state.isUnhealthy -> stringResource(R.string.settings_status_failing)
    row.connected -> stringResource(
        when (row.tier) {
            SourceTier.OFFICIAL -> R.string.settings_status_official
            SourceTier.SEMI_OFFICIAL -> R.string.settings_status_semi_official
            SourceTier.MANUAL -> R.string.settings_status_manual
        }
    )
    row.hasAutomaticChannel -> stringResource(R.string.settings_status_not_connected)
    else -> stringResource(R.string.settings_status_manual)
}

/**
 * 觸控 48dp、視覺 34dp、字形 15dp——三層刻意不相等,和 IconTapTarget 是同一個做法:
 * 手指要的是面積,眼睛要的是安靜。外圈那 7dp 的透明邊也順便把兩顆鈕在視覺上分開。
 */
@Composable
private fun ReorderButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = GaugeTheme.colors
    Box(
        modifier = Modifier
            .size(TapTarget)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(colors.glass)
                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription,
                Modifier.size(15.dp),
                tint = if (enabled) colors.textPrimary else colors.textTertiary.copy(alpha = 0.25f)
            )
        }
    }
}

@Composable
private fun IntervalPicker(current: SyncInterval, onSelect: (SyncInterval) -> Unit) {
    val colors = GaugeTheme.colors
    val options = SyncInterval.entries
    val labels = options.map { option ->
        when (option) {
            SyncInterval.MIN_5 -> stringResource(R.string.settings_interval_5)
            SyncInterval.MIN_15 -> stringResource(R.string.settings_interval_15)
            SyncInterval.MIN_30 -> stringResource(R.string.settings_interval_30)
            SyncInterval.MIN_60 -> stringResource(R.string.settings_interval_60)
        }
    }
    // 卡片內所有區塊共用 16 的水平內距,才不會第一塊比下面每一列都多凸出幾 dp
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            stringResource(R.string.settings_interval),
            style = GaugeTheme.typography.bodyMedium,
            color = colors.textPrimary
        )
        PillSegmented(
            options = labels,
            selectedIndex = options.indexOf(current),
            onSelect = { onSelect(options[it]) },
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            stringResource(R.string.settings_interval_hint),
            style = GaugeTheme.typography.caption.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textSecondary
        )
    }
}

/**
 * 「顯示邏輯」:主數字顯示已用還是剩餘。版型照抄 [IntervalPicker](標題 + 分段 + hint),
 * 兩列才會對齊。只影響怎麼呈現——顏色、門檻、通知、歷史圖永遠依已用量,hint 裡有講。
 */
/**
 * app 內的語言。選項只有兩個語言本身的名字(不隨目前語言翻譯,才找得到回去的路);
 * 選取狀態是「實際生效的語言」,所以跟隨系統的人也會看到其中一個被選起來。
 */
@Composable
private fun LanguagePicker(current: AppLanguage, onSelect: (AppLanguage) -> Unit) {
    val colors = GaugeTheme.colors
    val options = listOf(AppLanguage.ZH_TW, AppLanguage.EN)
    val labels = listOf("繁體中文", "English")
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            stringResource(R.string.settings_language),
            style = GaugeTheme.typography.bodyMedium,
            color = colors.textPrimary
        )
        PillSegmented(
            options = labels,
            selectedIndex = options.indexOf(current).coerceAtLeast(0),
            onSelect = { onSelect(options[it]) },
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            stringResource(R.string.settings_language_hint),
            style = GaugeTheme.typography.caption.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textSecondary
        )
    }
}

@Composable
private fun RingMetricPicker(current: RingMetric, onSelect: (RingMetric) -> Unit) {
    val colors = GaugeTheme.colors
    val options = RingMetric.entries
    val labels = options.map { option ->
        when (option) {
            RingMetric.FIVE_HOUR -> stringResource(R.string.settings_ring_five_hour)
            RingMetric.WEEKLY -> stringResource(R.string.settings_ring_weekly)
            RingMetric.HIGHEST -> stringResource(R.string.settings_ring_highest)
        }
    }
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            stringResource(R.string.settings_ring_metric),
            style = GaugeTheme.typography.bodyMedium,
            color = colors.textPrimary
        )
        PillSegmented(
            options = labels,
            selectedIndex = options.indexOf(current),
            onSelect = { onSelect(options[it]) },
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            stringResource(R.string.settings_ring_metric_hint),
            style = GaugeTheme.typography.caption.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textSecondary
        )
    }
}

@Composable
private fun UsageDisplayPicker(current: UsageDisplay, onSelect: (UsageDisplay) -> Unit) {
    val colors = GaugeTheme.colors
    val options = UsageDisplay.entries
    val labels = options.map { option ->
        when (option) {
            UsageDisplay.USED -> stringResource(R.string.settings_display_logic_used)
            UsageDisplay.REMAINING -> stringResource(R.string.settings_display_logic_remaining)
        }
    }
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            stringResource(R.string.settings_display_logic),
            style = GaugeTheme.typography.bodyMedium,
            color = colors.textPrimary
        )
        PillSegmented(
            options = labels,
            selectedIndex = options.indexOf(current),
            onSelect = { onSelect(options[it]) },
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            stringResource(R.string.settings_display_logic_hint),
            style = GaugeTheme.typography.caption.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textSecondary
        )
    }
}

/**
 * 一列開關。整列是一個 `toggleable(role = Switch)`,標題就是無障礙名稱:
 * GlassSwitch 本身沒有標籤,單獨放一顆讀屏只會念「開關」。
 * 開關自己的語意清掉(clearAndSetSemantics),避免合併後出現兩個可切換節點。
 */
@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null
) {
    val colors = GaugeTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = GaugeTheme.typography.bodyMedium, color = colors.textPrimary)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = GaugeTheme.typography.caption.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textSecondary
                )
            }
        }
        Box(Modifier.clearAndSetSemantics { }) { GlassSwitch(checked, onCheckedChange) }
    }
}

/** 資料區的圖示:34dp、圓角 12、White 12% 的小方塊。顏色表達語意(鎖 = ok、清除 = critical)。 */
@Composable
private fun IconTile(icon: ImageVector, tint: Color) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (tint == GaugeTheme.colors.critical) tint.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.12f)
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, Modifier.size(17.dp), tint = tint)
    }
}
