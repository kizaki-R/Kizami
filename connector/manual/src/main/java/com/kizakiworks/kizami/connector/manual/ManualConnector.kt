package com.kizakiworks.kizami.connector.manual

import com.kizakiworks.kizami.connector.api.ConnectorResult
import com.kizakiworks.kizami.connector.api.UsageConnector
import com.kizakiworks.kizami.core.model.Capability
import com.kizakiworks.kizami.core.model.CredentialKind
import com.kizakiworks.kizami.core.model.CredentialSpec
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.model.UsageSnapshot
import java.time.Duration

/**
 * 手動記錄的資料從哪來。由 `:app` 注入(實作在 core:data),
 * 這樣 connector 模組不用認識 Room——connector 之間、connector 對資料層都保持零耦合。
 */
fun interface ManualUsageSource {
    suspend fun latestFor(provider: ProviderId): List<UsageSnapshot>
}

/**
 * 「手動記錄也是一個 connector」。
 *
 * 這是整個資料流統一的關鍵:手動輸入的數字跟 Claude 端點回來的數字走同一條
 * pipeline、存同一張表、用同一個 UI 元件畫——UI 完全沒有特例分支。
 */
class ManualConnector(override val providerId: ProviderId, private val source: ManualUsageSource) : UsageConnector {

    override val tier = SourceTier.MANUAL

    override val capabilities = setOf(Capability.USAGE_PERCENT, Capability.RESET_TIME)

    /** 手動沒有對外請求,不需要節流。 */
    override val minPollInterval: Duration = Duration.ZERO

    override suspend fun testConnection(credentials: Credentials): ConnectorResult<Unit> =
        ConnectorResult.Success(Unit)

    override suspend fun fetchUsage(credentials: Credentials): ConnectorResult<List<UsageSnapshot>> =
        ConnectorResult.Success(source.latestFor(providerId))

    override fun credentialSpec() = CredentialSpec(
        kind = CredentialKind.NONE,
        fields = emptyList(),
        instructionsKey = "manual_instructions"
    )
}
