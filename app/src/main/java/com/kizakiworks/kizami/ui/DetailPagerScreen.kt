package com.kizakiworks.kizami.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kizakiworks.kizami.R
import com.kizakiworks.kizami.connector.api.ConnectorRegistry
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.data.UsageRefresher
import com.kizakiworks.kizami.core.designsystem.component.PageIndicator
import com.kizakiworks.kizami.core.designsystem.component.providerSharedBounds
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.feature.detail.DetailScreen
import com.kizakiworks.kizami.feature.detail.DetailViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 頁點本體的高度(32dp 點擊區)與它離底緣的間距;內容要讓出這段,免得最後一張卡被蓋住。 */
private val IndicatorHeight: Dp = 32.dp
private val IndicatorGap: Dp = 12.dp

/**
 * 詳情頁容器:可以左右滑動切換各家的詳情。
 *
 * pages 來源是 `GaugeSettings.visibleProviders`,與儀表板磚一一對應(含未連線者;
 * 其詳情頁沿用既有的空狀態與「連接」按鈕)。
 * 為什麼等設定載入才組 pager:rememberPagerState 的 initialPage 只在第一次組合時讀,
 * 若先拿空清單組出來,進入的那家就會落在錯的頁。
 */
@Composable
fun DetailPagerScreen(
    initial: ProviderId,
    graph: DataGraph,
    registry: ConnectorRegistry,
    refresher: UsageRefresher,
    onBack: () -> Unit,
    onOpenSetup: (ProviderId) -> Unit
) {
    val visibleFlow: Flow<List<ProviderId>?> = remember(graph) {
        graph.settings.settings.map { it.visibleProviders }
    }
    val visibleOrNull by visibleFlow.collectAsStateWithLifecycle(initialValue = null)
    val visible = visibleOrNull ?: return
    val pages = remember(visible, initial) { detailPages(visible, initial) }

    DetailPager(
        pages = pages,
        initial = initial,
        graph = graph,
        registry = registry,
        refresher = refresher,
        onBack = onBack,
        onOpenSetup = onOpenSetup
    )
}

/**
 * 進入的 provider 不在可見清單時(widget 深連結的邊界情形)附加到尾端。
 * 不附加的話 indexOf 會得到 -1,pager 就找不到進入的那一頁。
 */
private fun detailPages(visible: List<ProviderId>, initial: ProviderId): List<ProviderId> =
    if (initial in visible) visible else visible + initial

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DetailPager(
    pages: List<ProviderId>,
    initial: ProviderId,
    graph: DataGraph,
    registry: ConnectorRegistry,
    refresher: UsageRefresher,
    onBack: () -> Unit,
    onOpenSetup: (ProviderId) -> Unit
) {
    val pagerState = rememberPagerState(initialPage = pages.indexOf(initial).coerceAtLeast(0)) { pages.size }
    val scope = rememberCoroutineScope()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val contentBottom = if (pages.size > 1) navBottom + IndicatorHeight + IndicatorGap else navBottom
    val contentPadding = PaddingValues(bottom = contentBottom)

    val names = remember(pages) { pages.map { ProviderCatalog.brand(it).displayName } }
    val groupText = stringResource(R.string.detail_pager_group, pagerState.currentPage + 1, pages.size)
    val goToFormat = stringResource(R.string.detail_pager_go_to)

    Box(Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            // 只組合目前這一頁:每頁各自有 DetailViewModel 與網路狀態,預先組合相鄰頁會白白多打資料
            beyondViewportPageCount = 0,
            key = { pages[it].key }
        ) { index ->
            DetailPage(
                provider = pages[index],
                graph = graph,
                registry = registry,
                refresher = refresher,
                contentPadding = contentPadding,
                onBack = onBack,
                onOpenSetup = onOpenSetup
            )
        }

        PageIndicator(
            count = pages.size,
            current = pagerState.currentPage,
            onSelect = { target -> scope.launch { pagerState.animateScrollToPage(target) } },
            groupDescription = groupText,
            dotDescription = { goToFormat.format(names[it]) },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = navBottom + IndicatorGap)
        )
    }
}

/**
 * 單一頁:沿用既有 DetailScreen,不改它。外層 Box 掛共享邊界,key 與儀表板磚相同,
 * 展開 / 返回時才會和那塊磚補間。
 */
@Composable
private fun DetailPage(
    provider: ProviderId,
    graph: DataGraph,
    registry: ConnectorRegistry,
    refresher: UsageRefresher,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onOpenSetup: (ProviderId) -> Unit
) {
    // key 用 provider 分開:同一個 nav entry 底下每家各一份 VM,滑過去再滑回來狀態不會串掉
    val viewModel: DetailViewModel = viewModel(
        key = "detail-${provider.key}",
        factory = DetailViewModel.Factory(provider, graph, registry, refresher)
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().providerSharedBounds("provider-${provider.key}")) {
        DetailScreen(
            state = state,
            onBack = onBack,
            onRefresh = viewModel::refresh,
            onSetRange = viewModel::setRange,
            onOpenSetup = { onOpenSetup(provider) },
            onBumpCounter = viewModel::bumpCounter,
            onUndoCounter = viewModel::undoCounter,
            onResetCounter = viewModel::resetCounter,
            contentPadding = contentPadding
        )
    }
}
