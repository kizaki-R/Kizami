package com.kizakiworks.kizami.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.kizakiworks.kizami.WorkManagerRefresher
import com.kizakiworks.kizami.connector.api.ConnectorRegistry
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.designsystem.component.GaugeBackground
import com.kizakiworks.kizami.core.designsystem.component.LocalNavAnimatedVisibilityScope
import com.kizakiworks.kizami.core.designsystem.component.LocalSharedTransitionScope
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.feature.cost.CostScreen
import com.kizakiworks.kizami.feature.cost.CostViewModel
import com.kizakiworks.kizami.feature.dashboard.DashboardScreen
import com.kizakiworks.kizami.feature.dashboard.DashboardViewModel
import com.kizakiworks.kizami.feature.onboarding.OnboardingScreen
import com.kizakiworks.kizami.feature.onboarding.OnboardingViewModel
import com.kizakiworks.kizami.feature.settings.SettingsScreen
import com.kizakiworks.kizami.feature.settings.SettingsViewModel
import com.kizakiworks.kizami.sync.SyncScheduler
import com.kizakiworks.kizami.sync.SyncSideEffects
import com.kizakiworks.kizami.sync.UsageMonitorService
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

private const val ARG_PROVIDER = "providerId"
private const val EXIT_MS = 90
private const val ENTER_MS = 200

/** 遮罩全不透明的比例:大約正好蓋滿狀態列,多出的 12dp 才淡出。 */
private const val STATUS_SOLID = 0.76f

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun GaugeApp(
    glows: List<Color?> = emptyList(),
    startProvider: ProviderId? = null,
    onStartProviderHandled: () -> Unit = {},
    navController: NavHostController = rememberNavController()
) {
    val context = LocalContext.current
    val graph = remember { DataGraph.get(context) }
    val registry = remember { ConnectorRegistry.get() }
    val refresher = remember { WorkManagerRefresher(context.applicationContext) }
    val backdrop = rememberLayerBackdrop()

    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val showBottomBar = currentRoute in TopLevelTab.entries.map { it.route }

    val navInset = WindowInsets.navigationBars.asPaddingValues()
    val barSpace = navInset.calculateBottomPadding() + 82.dp
    val contentPadding = PaddingValues(bottom = barSpace)

    // 從 widget 深連結進來時直接落在該家的詳情頁
    androidx.compose.runtime.LaunchedEffect(startProvider) {
        if (startProvider != null) {
            navController.navigate("detail/${startProvider.key}")
            onStartProviderHandled()
        }
    }

    // layerBackdrop 掛在「背景 + 畫面」這一整層:底欄折射的是它錄到的內容,
    // 不透明的 bgBase 必須一起錄進去,否則沒字的地方是透明的,玻璃沒有東西可折。
    // 底欄刻意放在這一層之外(下面的 Box),否則會錄到自己。
    Box(Modifier.fillMaxSize()) {
        GaugeBackground(glows = glows, modifier = Modifier.layerBackdrop(backdrop)) {
            // SharedTransitionLayout 必須包住整個 NavHost:磚(dashboard)與詳情頁(detail)
            // 要在同一個 scope 裡才能互相補間邊界。為什麼不用 LocalNavAnimatedContentScope:
            // navigation-compose 2.8 的 composable lambda 本身就是 AnimatedContentScope,直接拿 this 即可。
            SharedTransitionLayout {
                CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                    NavHost(
                        navController = navController,
                        startDestination = TopLevelTab.DASHBOARD.route,
                        modifier = Modifier.fillMaxSize(),
                        enterTransition = { sharedAxisEnter() },
                        exitTransition = { sharedAxisExit() },
                        popEnterTransition = {
                            // 從詳情頁返回要立刻淡入,磚才接得上形變;分頁之間則照一般換頁,避免疊影
                            if (initialState.destination.route?.startsWith("detail/") == true) {
                                fadeIn(tween(220))
                            } else {
                                sharedAxisEnter()
                            }
                        },
                        popExitTransition = { sharedAxisExit() }
                    ) {
                        composable(
                            route = TopLevelTab.DASHBOARD.route,
                            // 往詳情頁走時只淡出:磚的形變交給共享邊界,其餘內容不要再水平位移搶戲
                            exitTransition = {
                                if (targetState.destination.route?.startsWith("detail/") == true) {
                                    fadeOut(tween(200))
                                } else {
                                    sharedAxisExit()
                                }
                            }
                        ) {
                            CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides this) {
                                val viewModel: DashboardViewModel = viewModel(
                                    factory = DashboardViewModel.Factory(graph, registry, refresher)
                                )
                                val state by viewModel.uiState.collectAsStateWithLifecycle()
                                DashboardScreen(
                                    state = state,
                                    onRefresh = viewModel::refresh,
                                    onOpenProvider = { navController.navigate("detail/${it.key}") },
                                    onConnectProvider = { navController.navigate("onboarding/${it.key}") },
                                    onOpenSettings = { navController.navigateToTab(TopLevelTab.SETTINGS) },
                                    contentPadding = contentPadding
                                )
                            }
                        }

                        composable(TopLevelTab.COST.route) {
                            val viewModel: CostViewModel = viewModel(factory = CostViewModel.Factory(graph))
                            val state by viewModel.uiState.collectAsStateWithLifecycle()
                            CostScreen(
                                state = state,
                                onChoosePlan = viewModel::choosePlan,
                                onRemovePlan = viewModel::removePlan,
                                onSetBillingDay = viewModel::setBillingDay,
                                onSetPrice = viewModel::setPrice,
                                contentPadding = contentPadding
                            )
                        }

                        composable(TopLevelTab.SETTINGS.route) {
                            val viewModel: SettingsViewModel = viewModel(
                                factory = SettingsViewModel.Factory(
                                    context.applicationContext,
                                    graph,
                                    registry,
                                    onSyncSettingsChanged = { interval, wifiOnly ->
                                        SyncScheduler.schedule(context.applicationContext, interval, wifiOnly)
                                    },
                                    onKeepAliveChanged = { enabled ->
                                        // 開關切下去立刻生效:開就把常駐服務拉起來,關就停掉那個常駐通知
                                        if (enabled) {
                                            UsageMonitorService.start(context.applicationContext)
                                        } else {
                                            UsageMonitorService.stop(context.applicationContext)
                                        }
                                    },
                                    onUsageDisplayChanged = {
                                        // 登記制的同步副作用(目前只有 widget 重繪,見 GaugeApplication)
                                        SyncSideEffects.dispatch(context.applicationContext)
                                    }
                                )
                            )
                            val state by viewModel.uiState.collectAsStateWithLifecycle()
                            SettingsScreen(
                                state = state,
                                onToggleProvider = viewModel::setProviderEnabled,
                                onMoveProvider = viewModel::moveProvider,
                                onOpenProviderSetup = { navController.navigate("onboarding/${it.key}") },
                                onSetInterval = viewModel::setSyncInterval,
                                onSetUsageDisplay = viewModel::setUsageDisplay,
                                onSetWifiOnly = viewModel::setWifiOnly,
                                onSetKeepAlive = viewModel::setKeepAlive,
                                onSetTheme = viewModel::setTheme,
                                onSetNotify80 = viewModel::setNotify80,
                                onSetNotify95 = viewModel::setNotify95,
                                onSetNotifyReset = viewModel::setNotifyReset,
                                onSetNotifyBilling = viewModel::setNotifyBilling,
                                onExport = viewModel::export,
                                onImport = viewModel::import,
                                onClearData = viewModel::clearAllUsage,
                                contentPadding = contentPadding
                            )
                        }

                        // 路由字串 detail/{providerId} 不可改:widget 深連結與 kizami://open/<key> 依賴它
                        composable(
                            route = "detail/{$ARG_PROVIDER}",
                            arguments = listOf(navArgument(ARG_PROVIDER) { type = NavType.StringType }),
                            enterTransition = { fadeIn(tween(220)) },
                            popExitTransition = { fadeOut(tween(200)) }
                        ) { entry ->
                            val provider = entry.providerArg() ?: return@composable
                            CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides this) {
                                DetailPagerScreen(
                                    initial = provider,
                                    graph = graph,
                                    registry = registry,
                                    refresher = refresher,
                                    onBack = { navController.popBackStack() },
                                    onOpenSetup = { navController.navigate("onboarding/${it.key}") }
                                )
                            }
                        }

                        composable(
                            route = "onboarding/{$ARG_PROVIDER}",
                            arguments = listOf(navArgument(ARG_PROVIDER) { type = NavType.StringType })
                        ) { entry ->
                            val provider = entry.providerArg() ?: return@composable
                            val viewModel: OnboardingViewModel = viewModel(
                                factory = OnboardingViewModel.Factory(provider, graph, registry, refresher)
                            )
                            val state by viewModel.uiState.collectAsStateWithLifecycle()
                            OnboardingScreen(
                                state = state,
                                onValueChange = viewModel::setValue,
                                onConnect = { viewModel.connect { navController.popBackStack() } },
                                onStartLogin = { viewModel.startLogin { navController.popBackStack() } },
                                onManualCode = viewModel::onManualCode,
                                onWebFetcherReady = viewModel::onWebFetcherReady,
                                onWebPageSettled = viewModel::onWebPageSettled,
                                onGoogleAccount = { email ->
                                    viewModel.onGoogleAccountChosen(email) { navController.popBackStack() }
                                },
                                onGoogleFailed = viewModel::onGoogleFailed,
                                onTabLaunched = viewModel::markTabLaunched,
                                onBrowserUnavailable = viewModel::onBrowserUnavailable,
                                onSwitchToPaste = viewModel::switchToPasteMode,
                                onCancelLogin = viewModel::cancelLogin,
                                onUseManual = { viewModel.useManual { navController.popBackStack() } },
                                onDisconnect = viewModel::disconnect,
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }
                }
            }
        }

        if (showBottomBar && currentRoute != TopLevelTab.DASHBOARD.route) {
            StatusBarScrim(Modifier.align(Alignment.TopCenter))
        }

        if (showBottomBar) {
            GaugeBottomBar(
                current = currentRoute,
                backdrop = backdrop,
                onSelect = navController::navigateToTab,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        bottom = navInset.calculateBottomPadding() + 12.dp
                    )
            )
        }
    }
}

private fun androidx.navigation.NavBackStackEntry.providerArg(): ProviderId? =
    arguments?.getString(ARG_PROVIDER)?.let(ProviderId::fromKey)

private fun NavHostController.navigateToTab(tab: TopLevelTab) {
    navigate(tab.route) {
        popUpTo(graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/**
 * 共享軸轉場:舊頁先淡出、新頁才淡入,帶 20dp 位移。
 * 兩者同時淡的話,中間幾幀兩頁的字會疊在一起看。
 */
private fun sharedAxisEnter(): EnterTransition =
    fadeIn(tween(ENTER_MS, delayMillis = EXIT_MS)) +
        slideInHorizontally(tween(ENTER_MS, delayMillis = EXIT_MS)) { it / 14 }

private fun sharedAxisExit(): ExitTransition =
    fadeOut(tween(EXIT_MS)) + slideOutHorizontally(tween(EXIT_MS)) { -it / 20 }

/**
 * 狀態列底下的漸層遮罩:清單往上捲時內容會鑽到時鐘和電量後面,疊在一起難讀。
 * 儀表板有自己的懸吊玻璃列,不套這個。
 */
@Composable
private fun StatusBarScrim(modifier: Modifier = Modifier) {
    val base = GaugeTheme.colors.bgBase
    val height = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .background(Brush.verticalGradient(0f to base, STATUS_SOLID to base, 1f to Color.Transparent))
    )
}
