package com.kizakiworks.kizami.feature.onboarding

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.kizakiworks.kizami.connector.api.ConnectorRegistry
import com.kizakiworks.kizami.connector.api.ConnectorResult
import com.kizakiworks.kizami.connector.api.UsageConnector
import com.kizakiworks.kizami.connector.api.detail
import com.kizakiworks.kizami.connector.api.errorKey
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.data.UsageRefresher
import com.kizakiworks.kizami.core.model.CredentialKind
import com.kizakiworks.kizami.core.model.CredentialSpec
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.OAuthConfig
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.oauth.DeviceCodeFlow
import com.kizakiworks.kizami.core.oauth.DeviceCodeResult
import com.kizakiworks.kizami.core.oauth.DeviceCodeStart
import com.kizakiworks.kizami.core.oauth.LoopbackRedirectServer
import com.kizakiworks.kizami.core.oauth.OAuthFlow
import com.kizakiworks.kizami.core.oauth.OidcDiscovery
import com.kizakiworks.kizami.core.oauth.Pkce
import com.kizakiworks.kizami.core.oauth.PkcePair
import com.kizakiworks.kizami.core.oauth.TokenOutcome
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ConnectStatus {
    data object Idle : ConnectStatus
    data object Testing : ConnectStatus
    data object Connected : ConnectStatus
    data class Failed(val errorKey: String) : ConnectStatus
}

/**
 * 進行中的登入流程。真正的登入在 Custom Tabs 裡,app 只顯示小對話框。
 */
sealed interface LoginFlow {
    /**
     * ChatGPT / Gemini 主流程:本機 loopback server 在聽,瀏覽器完成後自動回來
     * (成功頁會經 `kizami://oauth/return` 把 app 彈回前景)。
     * [canSwitchToPaste] = 這家還有託管 callback 的貼碼備援可切。
     * [canUseDeviceCode] = 這家的退路是 device code。
     */
    data class Loopback(
        val authorizeUrl: String,
        val tabLaunched: Boolean = false,
        val canSwitchToPaste: Boolean = false,
        val canUseDeviceCode: Boolean = false
    ) : LoginFlow

    /** 備援:託管 callback 頁顯示一次性碼,使用者貼回來。 */
    data class PasteCode(val authorizeUrl: String, val tabLaunched: Boolean = false) : LoginFlow

    /**
     * Device code flow(Grok / ChatGPT):畫面顯示短碼,使用者在任何瀏覽器開網頁確認,
     * app 在背景自己輪詢——**沒有貼碼、沒有 loopback、不需要任何傳入連線**。
     *
     * 一個 class 涵蓋三個階段([phase]),UI 才不用在三種狀態之間換 dialog 而閃一下。
     * 失敗也留在這個流程裡([failure] + [detail]),不是靜默關掉:ChatGPT 之前就是授權成功
     * 卻什麼都沒發生、使用者完全不知道卡在哪。
     */
    data class DeviceCode(
        val phase: DeviceCodePhase = DeviceCodePhase.REQUESTING,
        val userCode: String = "",
        val verificationUrl: String = "",
        /** 「開啟頁面」要開的網址;對方有給「碼已帶入」的版本時是那個。 */
        val openUrl: String = "",
        /** 碼失效的時間(epoch ms),UI 拿來倒數。 */
        val expiresAtMillis: Long = 0L,
        val failure: DeviceCodeFailure? = null,
        /** 失敗時對方的原話或狀態碼。 */
        val detail: String? = null,
        /** 這家還有 loopback / 貼碼的舊流程可退。 */
        val canFallback: Boolean = false,
        /** 確認頁已經開過了(轉螢幕時不要再開一次)。 */
        val tabLaunched: Boolean = false
    ) : LoginFlow
}

enum class DeviceCodePhase { REQUESTING, WAITING, FAILED }

enum class DeviceCodeFailure { EXPIRED, DENIED, FAILED }

data class OnboardingUiState(
    val provider: ProviderId,
    val spec: CredentialSpec?,
    val tier: SourceTier,
    val values: Map<String, String> = emptyMap(),
    val status: ConnectStatus = ConnectStatus.Idle,
    val alreadyConnected: Boolean = false,
    /** 非 null 時有一個登入流程在進行中。 */
    val login: LoginFlow? = null,
    /**
     * 失敗時對方實際說了什麼。
     *
     * 那是唯一能知道「到底卡在哪」的線索。顯示出來,不是寫進 log。
     */
    val detail: String? = null
) {
    val usesOAuth: Boolean get() = spec?.kind == CredentialKind.OAUTH_PKCE

    val canSubmit: Boolean
        get() = when {
            status == ConnectStatus.Testing -> false
            usesOAuth -> true
            else -> spec?.build(values) != null
        }
}

/**
 * 連接嚮導。流程刻意是「先測、測過才存」——
 * 存一個沒驗證過的憑證,使用者會以為連上了,然後在儀表板上看到一片空白。
 */
class OnboardingViewModel(
    private val provider: ProviderId,
    private val graph: DataGraph,
    registry: ConnectorRegistry,
    private val refresher: UsageRefresher
) : ViewModel() {

    private val connector: UsageConnector? = registry.automatic(provider)

    /** PKCE verifier 與 state 只活在記憶體裡,而且只活到這次授權結束。 */
    private var pkce: PkcePair? = null
    private var state: String? = null

    /** 這次登入實際用的參數(discovery 解析後的版本,交換 token 要用同一份)。 */
    private var activeConfig: OAuthConfig? = null

    /** 登入完成後要做的事(關頁面)。由 [startLogin] 收下,流程結束時用。 */
    private var pendingSuccess: (() -> Unit)? = null

    private var loopbackServer: LoopbackRedirectServer? = null

    /** device code 的輪詢協程。取消登入 / 離開畫面時要一併取消,否則會在背景白等到碼過期。 */
    private var deviceJob: Job? = null

    private val _uiState = MutableStateFlow(
        OnboardingUiState(
            provider = provider,
            spec = connector?.credentialSpec(),
            tier = connector?.tier ?: SourceTier.MANUAL,
            alreadyConnected = graph.credentials.isConnected(provider)
        )
    )
    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    fun setValue(key: String, value: String) {
        _uiState.update {
            it.copy(values = it.values + (key to value), status = ConnectStatus.Idle)
        }
    }

    /**
     * 按下「登入」:先(必要時)跑 OIDC discovery 換上最新端點,
     * 再決定走 device code、loopback 或貼碼。
     */
    fun startLogin(onSuccess: () -> Unit) {
        val spec = _uiState.value.spec ?: return
        pendingSuccess = onSuccess
        val config = spec.oauth ?: return
        viewModelScope.launch {
            // discovery 失敗會退回寫死的端點,所以這步永遠不會讓登入按鈕沒反應
            val resolved = withContext(Dispatchers.IO) { OidcDiscovery.resolve(config) }
            activeConfig = resolved

            // 有 device code 的家預設優先走它(xAI 在手機上不跳 loopback);
            // browserFirst 的家反過來,device code 只當退路
            if (resolved.deviceCode != null && !resolved.browserFirst) {
                startDeviceCode(resolved)
            } else {
                startBrowserLogin(resolved)
            }
        }
    }

    /** 瀏覽器授權流程(loopback,必要時貼碼)。device code 起不來時也退到這裡。 */
    private fun startBrowserLogin(resolved: OAuthConfig) {
        val newPkce = Pkce.generate()
        val newState = Pkce.state()
        pkce = newPkce
        state = newState
        // nonce 是 OIDC 的標準參數,兩個開源的 xAI 實作都帶——補上以貼近它們已知可動的
        // authorize 請求(我們自己不驗 nonce,它只會被回填進 id_token,帶著無害)。
        // 沒有 openid scope 的家(Google 的 Antigravity)不帶:那個參數對它沒有意義
        val authConfig = if ("openid" in resolved.scopes) {
            resolved.copy(extraAuthParams = resolved.extraAuthParams + ("nonce" to Pkce.state()))
        } else {
            resolved
        }
        val url = OAuthFlow.buildAuthorizeUrl(authConfig, newPkce, newState)

        val endpoint = LoopbackRedirectServer.parseEndpoint(resolved.redirectUri)
        if (resolved.preferPaste) {
            // xAI 在手機上「可能」不自動跳 loopback(看到過的是碼頁),
            // 所以貼碼框一定要在。但**同時**把 loopback 也開著:萬一瀏覽器真的跳回
            // 127.0.0.1,就自動完成、使用者根本不必貼(追平 iOS 的順暢)。
            // loopback 起不來(埠被佔)也無妨,還有貼碼這條底線
            endpoint?.let { startLoopback(it.port, it.path) }
            _uiState.update { it.copy(login = LoginFlow.PasteCode(url), status = ConnectStatus.Idle) }
            return
        }
        if (endpoint == null) {
            _uiState.update { it.copy(login = LoginFlow.PasteCode(url), status = ConnectStatus.Idle) }
            return
        }

        if (startLoopback(endpoint.port, endpoint.path)) {
            _uiState.update {
                it.copy(
                    login = LoginFlow.Loopback(
                        authorizeUrl = url,
                        canSwitchToPaste = resolved.pasteFallback != null,
                        canUseDeviceCode = resolved.browserFirst && resolved.deviceCode != null
                    ),
                    status = ConnectStatus.Idle
                )
            }
        } else if (resolved.browserFirst && resolved.deviceCode != null) {
            // 埠被別的程式占住時還有不需要埠的路可走,不必讓使用者卡死
            startDeviceCode(resolved)
        } else {
            clearLoginState()
            _uiState.update { it.copy(login = null, status = ConnectStatus.Failed("port_busy")) }
        }
    }

    /**
     * 要碼 → 顯示 → 在 ViewModel 的協程裡輪詢到有結論。
     *
     * **輪詢活在 viewModelScope,不靠任何傳入連線**:使用者切去瀏覽器確認、再切回來,
     * 這個協程一直在跑(app 行程在,它就在)。取消 = [cancelLogin] 取消這個 Job。
     */
    private fun startDeviceCode(config: OAuthConfig) {
        deviceJob?.cancel()
        loopbackServer?.close()
        loopbackServer = null
        // 退路 = 這家原本的 loopback / 貼碼設定還在(Gemini 沒有 device code,不會走到這裡)
        val canFallback = config.authorizeUrl.isNotBlank() && config.redirectUri.isNotBlank()
        _uiState.update {
            it.copy(login = LoginFlow.DeviceCode(canFallback = canFallback), status = ConnectStatus.Idle, detail = null)
        }

        deviceJob = viewModelScope.launch {
            when (val started = DeviceCodeFlow.start(config)) {
                is DeviceCodeStart.Failed -> failDevice(DeviceCodeFailure.FAILED, started.detail, canFallback)
                is DeviceCodeStart.Ready -> {
                    val session = started.session
                    _uiState.update {
                        it.copy(
                            login = LoginFlow.DeviceCode(
                                phase = DeviceCodePhase.WAITING,
                                userCode = session.userCode,
                                verificationUrl = session.verificationUrl,
                                openUrl = session.openUrl,
                                expiresAtMillis = session.expiresAtMillis,
                                canFallback = canFallback
                            )
                        )
                    }
                    when (val result = DeviceCodeFlow.await(config, session)) {
                        is DeviceCodeResult.Success -> {
                            _uiState.update { it.copy(login = null, status = ConnectStatus.Testing, detail = null) }
                            finishConnect(result.credentials)
                            clearLoginState()
                        }

                        DeviceCodeResult.Expired -> failDevice(DeviceCodeFailure.EXPIRED, null, canFallback)
                        DeviceCodeResult.Denied -> failDevice(DeviceCodeFailure.DENIED, null, canFallback)
                        is DeviceCodeResult.Failed -> failDevice(DeviceCodeFailure.FAILED, result.detail, canFallback)
                    }
                }
            }
        }
    }

    private fun failDevice(failure: DeviceCodeFailure, detail: String?, canFallback: Boolean) {
        _uiState.update {
            it.copy(
                login = LoginFlow.DeviceCode(
                    phase = DeviceCodePhase.FAILED,
                    failure = failure,
                    detail = detail,
                    canFallback = canFallback
                )
            )
        }
    }

    /**
     * device code 走不通(例如這個 client 不被允許用 device grant)→ 退回 loopback / 貼碼。
     * 由 [switchToPasteMode] 轉進來:`GaugeApp` 的回呼表不在這次能改的範圍,
     * 所以重用既有的「換成貼碼」回呼,而「再試一次」就是重按 [startLogin]。
     */
    private fun fallbackToBrowserLogin() {
        val config = activeConfig ?: return
        deviceJob?.cancel()
        deviceJob = null
        startBrowserLogin(config)
    }

    /**
     * loopback 自動流程走不通(例如對方拒絕 localhost redirect)時,
     * 一鍵切到同一個 client 的「貼碼」備援:關掉本機 server、
     * 換備援參數重出授權網址,瀏覽器會重開一次登入頁。
     */
    fun switchToPasteMode() {
        val current = _uiState.value.login
        if (current is LoginFlow.DeviceCode) {
            fallbackToBrowserLogin()
            return
        }
        if (current is LoginFlow.Loopback && current.canUseDeviceCode) {
            activeConfig?.let(::startDeviceCode)
            return
        }
        val fallback = activeConfig?.pasteFallback ?: return
        loopbackServer?.close()
        loopbackServer = null
        activeConfig = fallback

        val newPkce = Pkce.generate()
        val newState = Pkce.state()
        pkce = newPkce
        state = newState
        val url = OAuthFlow.buildAuthorizeUrl(fallback, newPkce, newState)
        _uiState.update { it.copy(login = LoginFlow.PasteCode(url), status = ConnectStatus.Idle) }
    }

    /** UI 已經把瀏覽器開出去了——記下來,轉螢幕時才不會再開一次。 */
    fun markTabLaunched() {
        _uiState.update {
            it.copy(
                login = when (val flow = it.login) {
                    is LoginFlow.Loopback -> flow.copy(tabLaunched = true)
                    is LoginFlow.PasteCode -> flow.copy(tabLaunched = true)
                    is LoginFlow.DeviceCode -> flow.copy(tabLaunched = true)
                    else -> flow
                }
            )
        }
    }

    /** 連瀏覽器都開不起來(裝置上沒有任何瀏覽器)。 */
    fun onBrowserUnavailable() {
        cancelLogin()
        _uiState.update { it.copy(status = ConnectStatus.Failed("no_browser")) }
    }

    fun cancelLogin() {
        clearLoginState()
        _uiState.update { it.copy(login = null) }
    }

    /** Claude:使用者把 callback 頁顯示的一次性碼貼回來。 */
    fun onManualCode(input: String) {
        val expectedState = state ?: return
        val code = OAuthFlow.extractManualCode(input, expectedState)
        if (code == null) {
            clearLoginState()
            _uiState.update { it.copy(login = null, status = ConnectStatus.Failed("oauth_denied")) }
            return
        }
        exchange(code)
    }

    /** Codex:loopback server 接到了瀏覽器的 redirect。 */
    private fun onLoopbackRedirect(redirectUrl: String) {
        val expectedState = state ?: return
        val code = OAuthFlow.extractCode(redirectUrl, expectedState)
        if (code == null) {
            // 對方把拒絕的原因放在 redirect 的 error 參數裡(例如 access_denied),帶出來給人看
            val uri = runCatching { Uri.parse(redirectUrl) }.getOrNull()
            val reason = listOfNotNull(uri?.getQueryParameter("error"), uri?.getQueryParameter("error_description"))
                .joinToString(": ")
                .ifBlank { "redirect had no authorization code (or state did not match)" }
            clearLoginState()
            _uiState.update {
                it.copy(login = null, status = ConnectStatus.Failed("oauth_denied"), detail = reason)
            }
            return
        }
        exchange(code)
    }

    /** 授權碼 → token → 測連線 → 存檔。 */
    private fun exchange(code: String) {
        val config = activeConfig ?: return
        val verifier = pkce?.verifier ?: return
        val sentState = state

        viewModelScope.launch {
            _uiState.update { it.copy(login = null, status = ConnectStatus.Testing) }

            _uiState.update { it.copy(detail = null) }
            when (val exchanged = OAuthFlow.exchangeCodeDetailed(config, code, verifier, sentState)) {
                is TokenOutcome.Success -> finishConnect(exchanged.credentials)
                // 對方的原話顯示出來:Google 的 redirect_uri_mismatch / invalid_client
                // 只存在 body 裡,吞掉就沒有任何線索
                is TokenOutcome.Rejected -> _uiState.update {
                    it.copy(
                        status = ConnectStatus.Failed("oauth_denied"),
                        detail = "HTTP ${exchanged.code} ${exchanged.body.flatten()}"
                    )
                }

                is TokenOutcome.Unexpected -> _uiState.update {
                    it.copy(status = ConnectStatus.Failed("oauth_changed"), detail = exchanged.detail)
                }

                is TokenOutcome.NetworkError -> _uiState.update {
                    it.copy(status = ConnectStatus.Failed("network_error"), detail = exchanged.detail)
                }
            }
            clearLoginState()
        }
    }

    private fun startLoopback(port: Int, path: String): Boolean {
        loopbackServer?.close()
        val server = LoopbackRedirectServer(port, path, returnLink = OAUTH_RETURN_LINK)
        return try {
            server.bind()
            loopbackServer = server
            viewModelScope.launch(Dispatchers.IO) {
                // close() 會讓它回 null——那是使用者取消,不是錯誤
                val redirect = server.awaitRedirect() ?: return@launch
                withContext(Dispatchers.Main) { onLoopbackRedirect(redirect) }
            }
            true
        } catch (_: IOException) {
            server.close()
            false
        }
    }

    private fun clearLoginState() {
        deviceJob?.cancel()
        deviceJob = null
        loopbackServer?.close()
        loopbackServer = null
        pkce = null
        state = null
        activeConfig = null
    }

    override fun onCleared() {
        clearLoginState()
    }

    /** 非 OAuth 的憑證走表單。 */
    fun connect(onSuccess: () -> Unit) {
        val current = _uiState.value
        val credentials = current.spec?.build(current.values) ?: return
        pendingSuccess = onSuccess

        viewModelScope.launch {
            _uiState.update { it.copy(status = ConnectStatus.Testing) }
            finishConnect(credentials)
        }
    }

    private suspend fun finishConnect(credentials: Credentials) {
        val connector = connector ?: return

        when (val result = connector.testConnection(credentials)) {
            is ConnectorResult.Success -> {
                withContext(Dispatchers.IO) { graph.credentials.save(provider, credentials) }
                graph.settings.setProviderEnabled(provider, true)
                graph.settings.setOnboarded(true)
                graph.providerState.clearKillSwitch(provider)
                _uiState.update { it.copy(status = ConnectStatus.Connected, alreadyConnected = true) }
                refresher.refresh(provider)
                // 排在 refresh 之後:服務一起來就會同步一輪,剛更新過的這家會被輪詢下限擋掉,不會連打兩次
                refresher.ensureBackgroundMonitor()
                pendingSuccess?.invoke()
                pendingSuccess = null
            }

            // detail 統一從 ConnectorResult 拿(見 connector:api 的擴充屬性),
            // 少了它失敗時只會顯示代號,查不出真因
            else -> _uiState.update {
                it.copy(status = ConnectStatus.Failed(result.errorKey ?: "unknown"), detail = result.detail)
            }
        }
    }

    /** 「先用手動就好」:一樣把這家打開,只是走手動 connector。 */
    fun useManual(onDone: () -> Unit) {
        viewModelScope.launch {
            graph.settings.setProviderEnabled(provider, true)
            graph.settings.setOnboarded(true)
            refresher.ensureBackgroundMonitor()
            onDone()
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            graph.usage.disconnect(provider)
            _uiState.update {
                it.copy(alreadyConnected = false, status = ConnectStatus.Idle, values = emptyMap())
            }
        }
    }

    class Factory(
        private val provider: ProviderId,
        private val graph: DataGraph,
        private val registry: ConnectorRegistry,
        private val refresher: UsageRefresher
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            OnboardingViewModel(provider, graph, registry, refresher) as T
    }

    private fun String.flatten(max: Int = DETAIL_MAX): String {
        val flat = replace('\n', ' ').replace('\r', ' ').trim()
        return if (flat.length <= max) flat else flat.take(max) + "…"
    }

    private companion object {
        const val DETAIL_MAX = 300

        /** loopback 成功頁把使用者彈回 app 的深連結,對應 manifest 的 kizami filter。 */
        const val OAUTH_RETURN_LINK = "kizami://oauth/return"
    }
}
