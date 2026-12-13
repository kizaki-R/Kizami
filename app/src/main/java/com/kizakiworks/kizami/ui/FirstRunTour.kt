package com.kizakiworks.kizami.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kizakiworks.kizami.R
import com.kizakiworks.kizami.core.datastore.AppLanguage
import com.kizakiworks.kizami.core.designsystem.component.BrandDot
import com.kizakiworks.kizami.core.designsystem.component.GaugeBackground
import com.kizakiworks.kizami.core.designsystem.component.GaugeIcons
import com.kizakiworks.kizami.core.designsystem.component.GaugeSurface
import com.kizakiworks.kizami.core.designsystem.component.LinearMeter
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import kotlinx.coroutines.launch

private const val LAST_PAGE = 4
private val ContentPadding = 28.dp

/**
 * 第一次開啟的四頁導覽:歡迎(語言切換在副標下方)→ 連接服務 → 看懂卡片 → 安全與提醒。
 *
 * 可以左右滑,也可以按下方按鈕。刻意**沒有「跳過」**:導覽只有四頁、每頁一句話,而跳過會讓人
 * 錯過「絕不代發 prompt」與非官方聲明那一頁。頁碼放在 [rememberPagerState](內部是 rememberSaveable),
 * 切換語言會重建 Activity,不能因此跳回第一頁。語言切換鍵只放第一頁與設定頁(見 SettingsScreen)。
 */
@Composable
fun FirstRunTour(
    language: AppLanguage,
    onSetLanguage: (AppLanguage) -> Unit,
    onFinish: () -> Unit,
    glows: List<Color?>,
    /** true = 最後一頁要兩項權限真的開了才能完成(首次安裝)。重看導覽時不擋。 */
    gated: Boolean = true,
    modifier: Modifier = Modifier
) {
    val pagerState = rememberPagerState(pageCount = { LAST_PAGE + 1 })
    val page = pagerState.currentPage
    val scope = rememberCoroutineScope()
    // 權限頁:偵測的是真實狀態,回到畫面就重讀;兩項都真的開了才能完成導覽
    val permissionHolder = rememberPermissionState()
    val permissions = permissionHolder.value
    val requestNotifications = rememberNotificationRequester(permissionHolder)
    val blocked = gated && page == LAST_PAGE && !permissions.allGranted

    GaugeBackground(glows = glows, modifier = modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(WindowInsets.statusBars.asPaddingValues())
                .padding(WindowInsets.navigationBars.asPaddingValues())
        ) {
            Spacer(Modifier.height(20.dp))

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) { current ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = ContentPadding)
                ) {
                    when (current) {
                        0 -> WelcomePage(language, onSetLanguage)
                        1 -> ConnectPage()
                        2 -> CardPage()
                        3 -> SafetyPage()
                        else -> PermissionPage(permissions, requestNotifications)
                    }
                }
            }

            PageDots(page, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 18.dp))
            TourButton(
                text = stringResource(
                    when {
                        blocked -> R.string.tour_wait_permissions
                        page == 0 -> R.string.tour_start
                        page == LAST_PAGE -> R.string.tour_done
                        else -> R.string.tour_next
                    }
                ),
                enabled = !blocked,
                onClick = {
                    if (page == LAST_PAGE) onFinish() else scope.launch { pagerState.animateScrollToPage(page + 1) }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = ContentPadding).padding(bottom = 20.dp)
            )
        }
    }
}

/**
 * 「中文 | EN」小切換鍵。選取的是實際生效的語言。
 * 玻璃風格(半透明填色 + 細邊),跟 app 其他控制項一致;不用純白實心塊,那在深色玻璃畫面裡太突兀。
 */
@Composable
private fun LanguageToggle(current: AppLanguage, onSelect: (AppLanguage) -> Unit, modifier: Modifier = Modifier) {
    val colors = GaugeTheme.colors
    Row(
        modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, Color.White.copy(alpha = 0.30f), CircleShape)
            .padding(3.dp)
    ) {
        listOf(AppLanguage.ZH_TW to "中文", AppLanguage.EN to "EN").forEach { (language, label) ->
            val selected = current == language
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (selected) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                    .border(1.5.dp, if (selected) Color.White.copy(alpha = 0.60f) else Color.Transparent, CircleShape)
                    .clickable(role = Role.RadioButton) { onSelect(language) }
                    .padding(horizontal = 20.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    style = GaugeTheme.typography.caption.copy(fontWeight = FontWeight.ExtraBold),
                    color = if (selected) colors.textPrimary else colors.textSecondary
                )
            }
        }
    }
}

/**
 * 導覽的主按鈕。清楚的細邊藥丸(淡底 + 1.5dp 邊),不用白底實心鈕,也不用霧面漸層。
 * 四頁同一個樣子:最後一頁也不加彩色漸層(試過冷到熱的淡色,比純白還難看)。
 */
@Composable
private fun TourButton(text: String, onClick: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier) {
    val alpha = if (enabled) 1f else 0.4f
    Box(
        modifier
            .height(56.dp)
            .clip(CircleShape)
            // 平的淡底 + 清楚的細邊。之前的上亮下暗白色漸層看起來霧霧的(像白內障),所以不要漸層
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

@Composable
private fun PageDots(page: Int, modifier: Modifier = Modifier) {
    val colors = GaugeTheme.colors
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(LAST_PAGE + 1) { index ->
            Box(
                Modifier
                    .height(8.dp)
                    .width(if (index == page) 22.dp else 8.dp)
                    .clip(CircleShape)
                    .background(if (index == page) colors.textPrimary else colors.textPrimary.copy(alpha = 0.28f))
            )
        }
    }
}

@Composable
private fun PageTitle(text: String) {
    Text(
        text,
        style = GaugeTheme.typography.screenTitle,
        color = GaugeTheme.colors.textPrimary,
        modifier = Modifier.padding(top = 12.dp)
    )
}

@Composable
private fun PageBody(text: String, center: Boolean = false) {
    Text(
        text,
        style = GaugeTheme.typography.body,
        color = GaugeTheme.colors.textSecondary,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
    )
}

@Composable
private fun ColumnScope.WelcomePage(language: AppLanguage, onSetLanguage: (AppLanguage) -> Unit) {
    Spacer(Modifier.height(36.dp))
    // 品牌圖示:啟動圖示的背景層 + 前景層疊在一起(自適應圖示不能直接給 painterResource)
    Box(
        Modifier
            .align(Alignment.CenterHorizontally)
            .size(188.dp)
            .clip(RoundedCornerShape(48.dp))
    ) {
        Image(painterResource(R.drawable.ic_launcher_background), contentDescription = null, modifier = Modifier.fillMaxSize())
        Image(
            painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = stringResource(R.string.app_name),
            modifier = Modifier.fillMaxSize()
        )
    }
    Spacer(Modifier.height(32.dp))
    Text(
        stringResource(R.string.tour_welcome_title),
        style = GaugeTheme.typography.screenTitle,
        color = GaugeTheme.colors.textPrimary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
    )
    PageBody(stringResource(R.string.tour_welcome_body), center = true)
    // 語言切換放在文字下方(偏高的位置),第一眼就看得到,不用往下找
    Spacer(Modifier.height(32.dp))
    LanguageToggle(language, onSetLanguage, Modifier.align(Alignment.CenterHorizontally))
}

@Composable
private fun ConnectPage() {
    PageTitle(stringResource(R.string.tour_connect_title))
    PageBody(stringResource(R.string.tour_connect_body))
    Spacer(Modifier.height(20.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ConnectRow(ProviderId.CLAUDE, R.string.tour_method_browser)
        ConnectRow(ProviderId.CHATGPT, R.string.tour_method_browser)
        ConnectRow(ProviderId.GROK, R.string.tour_method_browser)
        ConnectRow(ProviderId.OPENCODE_GO, R.string.tour_method_key)
    }
    Text(
        stringResource(R.string.tour_connect_note),
        style = GaugeTheme.typography.caption,
        color = GaugeTheme.colors.textTertiary,
        modifier = Modifier.padding(top = 14.dp)
    )
}

@Composable
private fun ConnectRow(provider: ProviderId, method: Int) {
    val brand = ProviderCatalog.brand(provider)
    GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BrandDot(Color(brand.dotColor), size = 12.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                brand.displayName,
                style = GaugeTheme.typography.bodyMedium,
                color = GaugeTheme.colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            Text(
                stringResource(method),
                style = GaugeTheme.typography.caption.copy(fontWeight = FontWeight.Bold),
                color = GaugeTheme.colors.textSecondary
            )
        }
    }
}

@Composable
private fun ColumnScope.CardPage() {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val claude = Color(ProviderCatalog.brand(ProviderId.CLAUDE).dotColor)
    PageTitle(stringResource(R.string.tour_card_title))
    Spacer(Modifier.height(18.dp))
    // 示意卡:跟儀表板上的磚同樣的版面(大數字 + 每個窗口一列),數字是範例
    GaugeSurface(
        Modifier.align(Alignment.CenterHorizontally).size(230.dp),
        shape = RoundedCornerShape(28.dp)
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandDot(claude, size = 10.dp)
                Spacer(Modifier.width(8.dp))
                Text("Claude", style = typography.bodyMedium, color = colors.textPrimary)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text("98%", style = typography.metric.copy(fontSize = 42.sp), color = colors.textPrimary)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.tour_card_used),
                    style = typography.caption,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            SampleRow(stringResource(R.string.tour_card_row_5h), "98%", 98f, stringResource(R.string.tour_card_t_5h), claude)
            Spacer(Modifier.height(8.dp))
            SampleRow(stringResource(R.string.tour_card_row_week), "84%", 84f, stringResource(R.string.tour_card_t_week), claude)
        }
    }
    Spacer(Modifier.height(24.dp))
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        NumberedLine(1, stringResource(R.string.tour_card_point_1))
        NumberedLine(2, stringResource(R.string.tour_card_point_2))
        NumberedLine(3, stringResource(R.string.tour_card_point_3))
        NumberedLine(4, stringResource(R.string.tour_card_point_4))
    }
}

@Composable
private fun SampleRow(label: String, percent: String, pct: Float, countdown: String, color: Color) {
    val typography = GaugeTheme.typography
    val colors = GaugeTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = typography.micro.copy(fontWeight = FontWeight.Bold),
            color = colors.textSecondary,
            modifier = Modifier.widthIn(min = 20.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            percent,
            style = typography.micro.copy(fontWeight = FontWeight.ExtraBold),
            color = colors.textPrimary,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 30.dp)
        )
        Spacer(Modifier.width(6.dp))
        LinearMeter(pct = pct, color = color, modifier = Modifier.weight(1f), height = 4.dp)
        Spacer(Modifier.width(6.dp))
        Text(countdown, style = typography.micro.copy(fontWeight = FontWeight.SemiBold), color = colors.textSecondary, maxLines = 1)
    }
}

@Composable
private fun NumberedLine(number: Int, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(GaugeTheme.colors.textPrimary),
            contentAlignment = Alignment.Center
        ) {
            Text(
                number.toString(),
                style = GaugeTheme.typography.caption.copy(fontWeight = FontWeight.ExtraBold),
                color = GaugeTheme.colors.bgBase
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = GaugeTheme.typography.body, color = GaugeTheme.colors.textPrimary)
    }
}

@Composable
private fun SafetyPage() {
    PageTitle(stringResource(R.string.tour_safe_title))
    Spacer(Modifier.height(20.dp))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SafetyCard(R.string.tour_safe_1_title, R.string.tour_safe_1_body, GaugeTheme.colors.ok)
        SafetyCard(R.string.tour_safe_2_title, R.string.tour_safe_2_body, Color(0xFF3A86FF))
        SafetyCard(R.string.tour_safe_3_title, R.string.tour_safe_3_body, GaugeTheme.colors.warn)
    }
    Text(
        stringResource(R.string.tour_safe_disclaimer),
        style = GaugeTheme.typography.caption,
        color = GaugeTheme.colors.textTertiary,
        modifier = Modifier.padding(top = 14.dp)
    )
}

@Composable
private fun SafetyCard(title: Int, body: Int, tint: Color) {
    GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(tint), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Icon(
                    GaugeIcons.Check,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = GaugeTheme.colors.onAccent
                )
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(stringResource(title), style = GaugeTheme.typography.bodyMedium, color = GaugeTheme.colors.textPrimary)
                Text(
                    stringResource(body),
                    style = GaugeTheme.typography.caption,
                    color = GaugeTheme.colors.textSecondary,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}
