package com.kizakiworks.kizami.core.data

import android.content.Context
import com.kizakiworks.kizami.core.model.ApiPrice
import com.kizakiworks.kizami.core.model.ApiPriceTier
import com.kizakiworks.kizami.core.model.EquivalentCost
import com.kizakiworks.kizami.core.model.PlanTemplate
import com.kizakiworks.kizami.core.model.PriceConfidence
import com.kizakiworks.kizami.core.model.ProviderId
import java.time.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 打包在 assets 的定價表。重點是**日期感知**:同一個模型可以有多段價格,
 * 取「今天 ≥ effective_from 的最後一筆」——例如 Sonnet 5 在 2026-09-01 調價。
 */
class PricingRepository(private val context: Context) {

    private val seed: PricingSeed by lazy { load() }

    val generatedAt: String get() = seed.generatedAt

    val apiPrices: List<ApiPrice> by lazy {
        seed.apiPrices.map { dto ->
            ApiPrice(
                vendor = dto.vendor,
                modelId = dto.modelId,
                displayName = dto.displayName,
                tiers = dto.tiers.map {
                    ApiPriceTier(
                        effectiveFrom = LocalDate.parse(it.effectiveFrom),
                        input = it.input,
                        cachedInput = it.cachedInput,
                        output = it.output
                    )
                }.sortedBy { it.effectiveFrom },
                verifiedAt = dto.verifiedAt?.let(LocalDate::parse)
            )
        }
    }

    val plans: List<PlanTemplate> by lazy {
        seed.subscriptionPlans.mapNotNull { dto ->
            val provider = ProviderId.fromKey(dto.provider) ?: return@mapNotNull null
            PlanTemplate(
                provider = provider,
                planId = dto.planId,
                displayName = dto.displayName,
                monthlyUsd = dto.monthlyUsd,
                confidence = when (dto.confidence.lowercase()) {
                    "high" -> PriceConfidence.HIGH
                    "low" -> PriceConfidence.LOW
                    else -> PriceConfidence.MEDIUM
                },
                note = dto.note
            )
        }
    }

    fun plansFor(provider: ProviderId): List<PlanTemplate> = plans.filter { it.provider == provider }

    fun priceFor(modelId: String): ApiPrice? =
        apiPrices.firstOrNull { it.modelId.equals(modelId, ignoreCase = true) }
            ?: apiPrices.firstOrNull { modelId.startsWith(it.modelId, ignoreCase = true) }

    /**
     * `cost = ((in − cached) × input + cached × cached_input + out × output) / 1M`
     *
     * cached 從 input 扣掉,因為端點回報的 input 通常**已含**快取命中的部分;
     * 不扣會把快取的便宜算成全價,結論就會偏貴。
     */
    fun equivalentCost(
        provider: ProviderId,
        modelId: String,
        inputTokens: Long,
        outputTokens: Long,
        cachedTokens: Long = 0,
        on: LocalDate = LocalDate.now(),
        estimated: Boolean = false
    ): EquivalentCost? {
        val tier = priceFor(modelId)?.tierOn(on) ?: return null
        val billableInput = (inputTokens - cachedTokens).coerceAtLeast(0)
        val cachedRate = tier.cachedInput ?: tier.input
        val usd = (billableInput * tier.input + cachedTokens * cachedRate + outputTokens * tier.output) / 1_000_000.0
        return EquivalentCost(
            provider = provider,
            modelId = modelId,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            cachedTokens = cachedTokens,
            usd = usd,
            estimated = estimated
        )
    }

    private fun load(): PricingSeed {
        val raw = context.assets.open(ASSET).bufferedReader().use { it.readText() }
        return Json { ignoreUnknownKeys = true }.decodeFromString(PricingSeed.serializer(), raw)
    }

    private companion object {
        const val ASSET = "pricing-seed.json"
    }
}

@Serializable
internal data class PricingSeed(
    @kotlinx.serialization.SerialName("schema_version") val schemaVersion: Int = 1,
    @kotlinx.serialization.SerialName("generated_at") val generatedAt: String = "",
    @kotlinx.serialization.SerialName("api_prices") val apiPrices: List<ApiPriceDto> = emptyList(),
    @kotlinx.serialization.SerialName("subscription_plans") val subscriptionPlans: List<PlanDto> = emptyList()
)

@Serializable
internal data class ApiPriceDto(
    val vendor: String,
    @kotlinx.serialization.SerialName("model_id") val modelId: String,
    @kotlinx.serialization.SerialName("display_name") val displayName: String,
    val tiers: List<TierDto> = emptyList(),
    @kotlinx.serialization.SerialName("verified_at") val verifiedAt: String? = null
)

@Serializable
internal data class TierDto(
    @kotlinx.serialization.SerialName("effective_from") val effectiveFrom: String,
    val input: Double,
    @kotlinx.serialization.SerialName("cached_input") val cachedInput: Double? = null,
    val output: Double
)

@Serializable
internal data class PlanDto(
    val provider: String,
    @kotlinx.serialization.SerialName("plan_id") val planId: String,
    @kotlinx.serialization.SerialName("display_name") val displayName: String,
    @kotlinx.serialization.SerialName("monthly_usd") val monthlyUsd: Double,
    val confidence: String = "medium",
    val note: String? = null
)
