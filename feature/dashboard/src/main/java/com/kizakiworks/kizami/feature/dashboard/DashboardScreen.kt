package com.kizakiworks.kizami.feature.dashboard

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kizakiworks.kizami.core.designsystem.component.BrandDot
import com.kizakiworks.kizami.core.designsystem.component.ClusterRing
import com.kizakiworks.kizami.core.designsystem.component.GaugeIcons
import com.kizakiworks.kizami.core.designsystem.component.GaugeSurface
import com.kizakiworks.kizami.core.designsystem.component.GlassSurface
import com.kizakiworks.kizami.core.designsystem.component.PillButton
import com.kizakiworks.kizami.core.designsystem.component.RingCluster
import com.kizakiworks.kizami.core.designsystem.component.StatusChip
import com.kizakiworks.kizami.core.designsystem.component.StatusDot
import com.kizakiworks.kizami.core.designsystem.format.formatCurrency
import com.kizakiworks.kizami.core.designsystem.format.formatUsd
import com.kizakiworks.kizami.core.designsystem.format.rememberNow
import com.kizakiworks.kizami.core.designsystem.format.windowShortLabel
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.ProviderUsageView
import com.kizakiworks.kizami.core.model.RingMetric
import com.kizakiworks.kizami.core.model.UsageDisplay
import com.kizakiworks.kizami.core.model.UsagePercent
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.time.Instant

/**
 * 這個畫面唯一的水平節奏:16dp。卡片邊、標題、免責聲明、玻璃列都落在這條線上。
 * bottom bar 自己的 20dp 側邊距不變——它是浮在內容上的獨立一層。
 */
private val contentGutter = 16.dp

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    state: DashboardUiState,
    onRefresh: () -> Unit,
    onOpenProvider: (ProviderId) -> Unit,
    onConnectProvider: (ProviderId) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    val colors = GaugeTheme.colors
    val now by rememberNow()
    val listState = rememberLazyListState()
    val hazeState = rememberHazeState()
    val pullState = rememberPullToRefreshState()

    // 總覽(index 0)整個捲出畫面之後,玻璃列才浮出。
    // 舊條件的 firstVisibleItemScrollOffset > 40 是「像素」不是 dp,在 3x 螢幕上約 13dp 就成立,
    // 玻璃列會在總覽還看得見的時候疊上來——同一批資訊同時出現兩次。
    // 用 index 就不需要猜總覽有多高,也保證兩層永遠不同時在場。
    val barVisible by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 }
    }
    val barAlpha by animateFloatAsState(if (barVisible) 1f else 0f, tween(220), label = "topBar")

    val statusInset = WindowInsets.statusBars.asPaddingValues()

    Box(modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = onRefresh,
            state = pullState,
            indicator = {
                PullIndicator(
                    isRefreshing = state.refreshing,
                    progress = { pullState.distanceFraction },
                    modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = statusInset.calculateTopPadding() + 56.dp)
                )
            }
        ) {
            LazyColumn(
                state = listState,
                modifier =
                Modifier
                    .fillMaxSize()
                    .hazeSource(hazeState)
                    .fadeUnderStatusBar(statusInset.calculateTopPadding()),
                contentPadding =
                PaddingValues(
                    start = contentGutter,
                    end = contentGutter,
                    // 要大於狀態列淡出的結束點(見 fadeUnderStatusBar),停在頂端時才不會被淡到
                    top = statusInset.calculateTopPadding() + 18.dp,
                    // GaugeApp 傳進來的是 navInset + 82dp,而 bar 實際只佔 navInset + 74dp
                    // (62dp 高 + 12dp 底距),等於已經自帶 8dp 餘裕。再加 12dp,
                    // 最後一項離 bar 頂緣正好 20dp。底部留白由這裡一手決定,
                    // 免責聲明自己不再加下緣。
                    bottom = contentPadding.calculateBottomPadding() + 12.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "overview") {
                    OverviewHeader(state = state, onRefresh = onRefresh)
                }

                if (state.hasProviders) {
                    item(key = "cluster") {
                        ClusterCard(state, now)
                    }
                }

                // 兩欄磚用 chunked(2) + 每列一個 Row。磚自己鎖成正方形,同一列的兩塊自然等高,
                // 不必再靠 IntrinsicSize 量內容(內容多寡也就不會把磚撐成長方形)。
                items(
                    count = (state.providers.size + 1) / 2,
                    key = { rowIndex -> state.providers[rowIndex * 2].provider.key }
                ) { rowIndex ->
                    val pair = state.providers.drop(rowIndex * 2).take(2)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        pair.forEach { view ->
                            ProviderTile(
                                view = view,
                                now = now,
                                pollInterval = state.pollInterval,
                                usageDisplay = state.usageDisplay,
                                modifier = Modifier.weight(1f),
                                onConnect = { onConnectProvider(view.provider) },
                                onClick = {
                                    // 沒有自動管道的家(Gemini)永遠不會 connected,送去連接頁
                                    // 只會看到一個沒東西可連的畫面然後被彈回來——那是條死路,
                                    // 而詳情頁才有它唯一的輸入方式
                                    val needsConnecting = view.hasAutomaticChannel &&
                                        view.primary == null &&
                                        !view.connected
                                    if (needsConnecting) {
                                        onConnectProvider(view.provider)
                                    } else {
                                        onOpenProvider(view.provider)
                                    }
                                }
                            )
                        }
                        // 奇數時最後一列右邊放空的 weight,磚才不會被撐成整寬
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }

                if (!state.loading && !state.hasProviders) {
                    item(key = "empty") { NoProvidersCard(onOpenSettings) }
                }

                item(key = "disclaimer") { Disclaimer() }
            }
        }

        // 頂部玻璃列。alpha 0 不等於不存在:Compose 的命中測試不看 alpha,
        // 全透明的玻璃列照樣會把觸控吃掉。在列表頂端時它會蓋住標題列,
        // 不把整條拿掉,下拉刷新的起手就會被它吃掉。
        // 用 alpha 當條件而不是 barVisible,淡出動畫才播得完再消失。
        if (barAlpha > 0f) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .alpha(barAlpha)
            ) {
                GlassSurface(
                    hazeState = hazeState,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp),
                    blurRadius = 22.dp
                ) {
                    // 用 Box 不用 Row:字標要對整條列置中,不受右邊狀態點有幾顆影響
                    Box(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(top = statusInset.calculateTopPadding())
                            .padding(start = contentGutter, end = contentGutter, top = 6.dp, bottom = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Wordmark(letterHeight = 18.dp, onRefresh = onRefresh)
                        // 這裡刻意不再放一次金額。玻璃列是總覽捲走後的「濃縮版」,
                        // 濃縮的價值在於補上此刻看不到的東西——你在哪一頁、四家健不健康;
                        // 而金額在總覽已經是主角,Cost 分頁還會再講一次。同一個數字在畫面上出現兩次,
                        // 第二次不會更有用,只會讓人懷疑兩邊算的是不是同一件事。
                        Box(Modifier.align(Alignment.CenterEnd)) { StatusDotRow(state.providers) }
                    }
                }
            }
        }
    }
}

/**
 * 內容鑽到透明的狀態列底下時自己淡出,不在系統的狀態列上蓋任何底色(Fitz:不要動系統)。
 * 用 DstIn 遮的是內容的透明度,背後的環境光照常透出。淡出結束點不超過列表的上邊距,停在頂端時看不出差別。
 */
private fun Modifier.fadeUnderStatusBar(statusBar: Dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color.Black),
                startY = statusBar.toPx(),
                endY = (statusBar + 18.dp).toPx()
            ),
            blendMode = BlendMode.DstIn
        )
    }

/**
 * 發光字標(brand-kit-neon 的 wordmark-neon.svg 轉成的位圖;光暈是模糊濾鏡,向量圖示畫不出來)。
 * 原圖 610×240、字高 100、四周各 70 是光暈留白,所以用字高換算整張尺寸;左右留白對稱,整張置中字就置中。
 * 拿掉刷新鈕後 TalkBack 使用者沒有下拉手勢可用,補一個自訂動作。
 */
@Composable
private fun Wordmark(letterHeight: Dp, onRefresh: () -> Unit) {
    val refresh = stringResource(R.string.dashboard_refresh)
    val unit = letterHeight / 100f
    Image(
        painter = painterResource(R.drawable.wordmark_neon),
        contentDescription = stringResource(R.string.dashboard_title),
        modifier = Modifier
            .size(width = unit * 610f, height = unit * 240f)
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(refresh) {
                        onRefresh()
                        true
                    }
                )
            }
    )
}

/**
 * 總覽:標題 → 大金額 → 狀態膠囊。數字是主角,其他都退到旁邊。
 * 膠囊的點是這頁少數會出現綠色的地方:有問題的家 → critical,否則 ok。
 */
@Composable
private fun OverviewHeader(state: DashboardUiState, onRefresh: () -> Unit) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
    ) {
        Column(
            modifier = Modifier.alignBy(LastBaseline),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.dashboard_monthly_spend),
                style = typography.caption.copy(fontSize = 13.sp, lineHeight = 18.sp),
                color = colors.textSecondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = formatUsd(state.monthlyTotalUsd),
                    style = typography.display,
                    color = colors.textPrimary,
                    modifier = Modifier.alignByBaseline()
                )
                Text(
                    text = stringResource(R.string.dashboard_per_month),
                    style = typography.body,
                    color = colors.textSecondary,
                    modifier = Modifier.alignByBaseline()
                )
            }
        }
        Spacer(Modifier.weight(1f))
        // 右欄的底緣當成基線,膠囊就和金額數字的底部切齊
        Column(
            modifier = Modifier.alignBy { it.measuredHeight },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Wordmark(letterHeight = 20.dp, onRefresh = onRefresh)
            StatusChip(
                dotColor = when {
                    state.loading -> colors.textTertiary
                    state.unhealthyCount > 0 -> colors.critical
                    else -> colors.ok
                },
                text = subtitleFor(state)
            )
        }
    }
}

/**
 * 一排狀態燈,只給懸吊玻璃列用。
 *
 * 沒有上限:全 app 就是 CLAUDE / CHATGPT / GEMINI / GROK 四家,
 * 原本的 take(8) 是永遠不會觸發的截斷,只會在有人新增第九家時無聲吃掉一顆燈。
 */
@Composable
private fun StatusDotRow(
    providers: List<ProviderUsageView>,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        providers.forEach { view -> StatusDot(view.utilizationPct) }
    }
}

@Composable
private fun subtitleFor(state: DashboardUiState): String =
    when {
        state.loading -> stringResource(R.string.dashboard_loading)
        state.unhealthyCount > 0 ->
            stringResource(R.string.dashboard_subtitle_issues, state.providers.size, state.unhealthyCount)
        else -> stringResource(R.string.dashboard_subtitle, state.providers.size)
    }

private fun ProviderUsageView.isBroken(): Boolean = state.isUnhealthy || state.killSwitched

/**
 * 總覽環卡:左邊同心四環(外圈 = 排序第一的家),右邊圖例。
 * 異常的家:環淡到 α 0.45(留住最後一筆的位置),圖例的值換成 critical 的「異常」;
 * 沒資料的家只畫底軌、值是「—」。環的顏色分工見 `GaugeColors.levelColor`。
 */
@Composable
private fun ClusterCard(state: DashboardUiState, now: Instant) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val issue = stringResource(R.string.dashboard_issue)

    val display = state.usageDisplay

    // 每家環與圖例用同一個窗口(由設定決定);兩處各挑一次會讓環和數字對不上
    val shown = state.providers.map { it.ringSnapshot(state.ringMetric) }

    val rings = state.providers.mapIndexed { i, view ->
        val snap = shown[i]
        // used 只拿來決定顏色;環長度走 UsagePercent.arc,剩餘模式 = 剩餘 %
        val used = snap
            ?.takeUnless { ProviderCatalog.isPolicyBlocked(view.provider) }
            ?.takeIf { it.windowType != WindowType.BALANCE }
            ?.utilizationPct
        // 很久沒更新的數字不畫進環(空成底軌,與圖例的「—」一致);顏色仍照已用值
        val veryStale = snap?.let { it.windowType != WindowType.BALANCE && it.isVeryStale(now) } == true
        val brand = Color(view.brand.dotColor)
        ClusterRing(
            pct = if (veryStale) null else UsagePercent.arc(used, display),
            color = colors.levelColor(used, brand),
            dimmed = view.isBroken()
        )
    }

    // 圖例的值同時是環的文字替代:整組環只念一次。
    // 百分比要講明「已使用 / 剩餘」,異常、「—」、金額照舊直接念
    val paused = stringResource(R.string.dashboard_legend_blocked)
    val legends = state.providers.mapIndexed { i, view ->
        if (ProviderCatalog.isPolicyBlocked(view.provider)) {
            LegendValue(paused)
        } else {
            legendValue(view, shown[i], issue, display, now, tagged = state.ringMetric == RingMetric.HIGHEST)
        }
    }
    val legendA11y = if (display == UsageDisplay.USED) R.string.dashboard_legend_a11y_used else R.string.dashboard_legend_a11y_left
    val description = state.providers.indices.map { i ->
        val name = state.providers[i].brand.displayName
        val legend = legends[i]
        if (legend.isPercent) stringResource(legendA11y, name, legend.text) else "$name ${legend.text}"
    }.joinToString(", ")

    GaugeSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RingCluster(rings = rings, contentDescription = description)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                state.providers.forEachIndexed { i, view ->
                    val blocked = ProviderCatalog.isPolicyBlocked(view.provider)
                    val broken = !blocked && view.isBroken()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BrandDot(
                            if (blocked) colors.textTertiary else Color(view.brand.dotColor).copy(alpha = if (broken) 0.5f else 1f),
                            size = 8.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = view.brand.displayName,
                            style = typography.caption.copy(
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = when {
                                blocked -> colors.textTertiary
                                broken -> colors.textSecondary
                                else -> colors.textPrimary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (broken) {
                            Text(text = issue, style = typography.caption, color = colors.critical, maxLines = 1)
                        } else {
                            // 「較高者」模式下同一排可能是 5H 也可能是週,不標就不知道在講哪個
                            legends[i].tag?.let { tag ->
                                Text(
                                    text = tag,
                                    style = typography.micro.copy(fontWeight = FontWeight.Bold),
                                    color = colors.textTertiary,
                                    maxLines = 1
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = legends[i].text,
                                style = typography.caption.copy(
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = if (blocked) colors.textTertiary else colors.percentColor(shown[i]?.utilizationPct),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 圖例的一格:[isPercent] 為 true 才需要讀屏補上「已使用 / 剩餘」。 */
private data class LegendValue(val text: String, val isPercent: Boolean = false, val tag: String? = null)

/**
 * 圖例右邊的值:百分比(跟著主數字);餘額型給金額(它沒有百分比);異常 / 沒資料各自的字。
 * 很久沒更新的百分比不秀(見 UsageSnapshot.isVeryStale),與磚上的「—」一致。
 */
@Composable
private fun legendValue(
    view: ProviderUsageView,
    primary: UsageSnapshot?,
    issue: String,
    display: UsageDisplay,
    now: Instant,
    tagged: Boolean
): LegendValue {
    val big = primary?.let { UsagePercent.big(it.utilizationPct, display) }
    return when {
        view.isBroken() -> LegendValue(issue)
        primary == null -> LegendValue("—")
        primary.windowType == WindowType.BALANCE -> LegendValue(formatCurrency(primary.remaining ?: 0.0, primary.currency))
        big == null || primary.isVeryStale(now) -> LegendValue("—")
        else -> LegendValue(
            "$big%",
            isPercent = true,
            tag = if (tagged && primary.windowType != WindowType.BALANCE) windowShortLabel(primary.windowType) else null
        )
    }
}

@Composable
private fun NoProvidersCard(onOpenSettings: () -> Unit) {
    val colors = GaugeTheme.colors
    GaugeSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                stringResource(R.string.dashboard_empty_title),
                style = GaugeTheme.typography.title,
                color = colors.textPrimary
            )
            Text(
                stringResource(R.string.dashboard_empty_body),
                style = GaugeTheme.typography.body,
                color = colors.textSecondary
            )
            Spacer(Modifier.height(4.dp))
            PillButton(
                text = stringResource(R.string.dashboard_empty_action),
                onClick = onOpenSettings,
                icon = GaugeIcons.Plus
            )
        }
    }
}

/**
 * 誠實揭露。放在列表最底,不做成彈窗——沒人會讀彈窗。
 * 字色用 textTertiary 的原值(68%):再疊透明度會掉到彩色光暈上讀不清楚的程度。
 * 底部留白由 LazyColumn 的 contentPadding 一手決定。
 */
@Composable
private fun Disclaimer() {
    Text(
        text = stringResource(R.string.dashboard_disclaimer),
        style = GaugeTheme.typography.micro,
        color = GaugeTheme.colors.textTertiary,
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp)
    )
}

/**
 * 下拉刷新指示器。不用 Material 預設的那顆膠囊——它有自己的容器色與陰影,
 * 在這個配色裡會像貼上去的異物。這裡就是一段跟進度環同語彙的細弧。
 */
@Composable
private fun PullIndicator(
    isRefreshing: Boolean,
    progress: () -> Float,
    modifier: Modifier = Modifier
) {
    val colors = GaugeTheme.colors
    val transition = rememberInfiniteTransition(label = "pull")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "spin"
    )

    val fraction = progress().coerceIn(0f, 1f)
    if (!isRefreshing && fraction <= 0.01f) return

    Canvas(
        modifier
            .size(22.dp)
            .alpha(if (isRefreshing) 1f else fraction)
    ) {
        drawArc(
            color = colors.accent,
            startAngle = if (isRefreshing) rotation else -90f,
            sweepAngle = if (isRefreshing) 300f else 300f * fraction,
            useCenter = false,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}
