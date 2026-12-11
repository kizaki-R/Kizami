package com.kizakiworks.kizami.core.model

/**
 * 品牌識別。enum 用品牌名,對應的 connector 模組用公司名(CHATGPT = connector:codex)。
 *
 * 只收訂閱型的幾家。
 * Kimi / GLM / DeepSeek 屬於「API 餘額」型——查的是加值餘額而不是訂閱額度,
 * 跟這個 app 的主題(訂閱還剩多少)其實是兩回事。
 * [fromKey] 對舊資料回 null,所以資料庫裡殘留的那幾家會被安靜忽略,不必寫遷移。
 */
enum class ProviderId(val key: String) {
    CLAUDE("claude"),
    CHATGPT("chatgpt"),
    GEMINI("gemini"),
    GROK("grok"),
    OPENCODE_GO("opencode_go");

    companion object {
        fun fromKey(key: String): ProviderId? = entries.firstOrNull { it.key == key }
    }
}

/** 資料來源層級,決定 UI 上的風險揭露與輪詢下限。 */
enum class SourceTier {
    /** 有文件、API key 認證。 */
    OFFICIAL,

    /** 無文件但結構化;使用者自備憑證,唯讀查詢。 */
    SEMI_OFFICIAL,

    /** 使用者手動記錄。 */
    MANUAL
}

/** connector 能提供什麼,UI 據此決定要畫哪些區塊。 */
enum class Capability {
    USAGE_PERCENT,
    RESET_TIME,
    TOKEN_COUNT,
    BALANCE,
    MULTI_WINDOW
}

/**
 * 靜態品牌資料。四家各自有顏色:環、條、點都吃品牌色,
 * 一眼分得出誰是誰。所以這裡是亮色,不再是降飽和的識別點。
 */
data class ProviderBrand(
    val id: ProviderId,
    val displayName: String,
    /** 環、點、條用的亮色 ARGB。 */
    val dotColor: Long,
    /** 環境光用:比 [dotColor] 深、飽和,大面積模糊後才不會發白。 */
    val glowColor: Long,
    /** 官方用量頁,手動模式的「去看一眼」深連結。 */
    val usagePageUrl: String?
)

object ProviderCatalog {
    // Grok 的品牌色近乎白色,光暈另外給紫色:照品牌色打光會泛白,壓成深藍灰又讓那一角發黑
    private val brands = listOf(
        ProviderBrand(ProviderId.CLAUDE, "Claude", 0xFFF4A57F, 0xFFE08A5F, "https://claude.ai/settings/usage"),
        ProviderBrand(ProviderId.CHATGPT, "ChatGPT", 0xFF5FD3B5, 0xFF3FB59A, "https://chatgpt.com/#settings"),
        ProviderBrand(ProviderId.GEMINI, "Antigravity", 0xFF7F9BFF, 0xFF5B7CFF, "https://gemini.google.com/u/0/settings/usage"),
        ProviderBrand(ProviderId.GROK, "Grok", 0xFFDDE1E8, 0xFF8B5CF6, "https://grok.com/settings"),
        ProviderBrand(ProviderId.OPENCODE_GO, "OpenCode Go", 0xFFC9E265, 0xFF8FB93A, "https://opencode.ai/auth")
    ).associateBy { it.id }

    fun brand(id: ProviderId): ProviderBrand = brands.getValue(id)

    /**
     * 對方官方條款不允許第三方 app 用這條管道的家:不註冊自動 connector(所以完全不會拿憑證去抓),
     * UI 反灰並寫明原因。這是**唯一的開關**,要恢復只改這裡。
     *
     * Antigravity:`antigravity.google/terms` §6 禁止在第三方軟體使用其 OAuth token。
     */
    fun isPolicyBlocked(id: ProviderId): Boolean = id == ProviderId.GEMINI

    /** 儀表板預設排序,。 */
    val defaultOrder: List<ProviderId> = listOf(
        ProviderId.CLAUDE,
        ProviderId.CHATGPT,
        ProviderId.GROK,
        ProviderId.OPENCODE_GO,
        ProviderId.GEMINI
    )
}
