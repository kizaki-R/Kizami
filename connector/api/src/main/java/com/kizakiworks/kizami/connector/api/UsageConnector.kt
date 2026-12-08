package com.kizakiworks.kizami.connector.api

import com.kizakiworks.kizami.core.model.Capability
import com.kizakiworks.kizami.core.model.CredentialSpec
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.model.UsageSnapshot
import java.time.Duration

/**
 * 全案最關鍵的抽象。新增一家 = 新增一個模組 + 在 [ConnectorRegistry] 登記,
 * 其他程式碼零改動。feature 層永遠只認這個介面,不認任何具體 connector。
 */
interface UsageConnector {

    val providerId: ProviderId

    val tier: SourceTier

    val capabilities: Set<Capability>

    /**
     * 輪詢下限。orchestrator 強制尊重——即使使用者把同步間隔設成 15 分鐘,
     * 這裡寫 30 分鐘就是 30 分鐘。Claude 端點 429 之後會封數小時,別鐵齒。
     */
    val minPollInterval: Duration

    suspend fun testConnection(credentials: Credentials): ConnectorResult<Unit>

    suspend fun fetchUsage(credentials: Credentials): ConnectorResult<List<UsageSnapshot>>

    /** 告訴 onboarding UI 要跟使用者要什麼。 */
    fun credentialSpec(): CredentialSpec
}
