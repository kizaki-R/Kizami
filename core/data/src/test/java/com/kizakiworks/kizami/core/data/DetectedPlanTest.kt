package com.kizakiworks.kizami.core.data

import com.kizakiworks.kizami.core.model.PlanTemplate
import com.kizakiworks.kizami.core.model.PriceConfidence
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.Subscription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 偵測到的方案怎麼跟 `subscriptions` 表合併。
 *
 * 最重要的是最後那組測試:**使用者自己選的方案不可以被偵測蓋掉**。
 * 那一列帶著月費、可能還手改過金額與扣款日,而偵測只知道一個名字——
 * 蓋下去就等於月支出總覽開始說一個沒有人輸入過的數字。
 */
class DetectedPlanTest {

    private val claudePlans = listOf(
        template(ProviderId.CLAUDE, "pro", "Pro", 20.0),
        template(ProviderId.CLAUDE, "max_5x", "Max 5x", 100.0),
        template(ProviderId.CLAUDE, "max_20x", "Max 20x", 200.0)
    )

    private val chatgptPlans = listOf(
        template(ProviderId.CHATGPT, "plus", "Plus", 20.0),
        template(ProviderId.CHATGPT, "pro", "Pro", 200.0)
    )

    // 與 pricing-seed.json 一致:pro 的顯示名是 "Pro 200",而 connector 只會回報 "Pro"
    private val chatgptProTiers = listOf(
        template(ProviderId.CHATGPT, "plus", "Plus", 20.0),
        template(ProviderId.CHATGPT, "pro", "Pro 200", 200.0),
        template(ProviderId.CHATGPT, "pro_100", "Pro 100", 100.0),
        template(ProviderId.CHATGPT, "pro_500", "Pro 500", 500.0)
    )

    private fun template(provider: ProviderId, id: String, name: String, usd: Double) =
        PlanTemplate(provider, id, name, usd, PriceConfidence.HIGH)

    private fun merge(
        detected: String,
        existing: Subscription? = null,
        provider: ProviderId = ProviderId.CLAUDE,
        templates: List<PlanTemplate> = claudePlans,
        alreadyAutoFilled: Boolean = false
    ) = DetectedPlan.merge(provider, detected, existing, templates, alreadyAutoFilled)

    @Test
    fun `a detected plan that matches the price table brings its price along`() {
        val merged = checkNotNull(merge("Max 5x"))

        assertEquals(ProviderId.CLAUDE, merged.provider)
        assertEquals("max_5x", merged.planId)
        assertEquals("Max 5x", merged.planName)
        assertEquals(100.0, merged.monthlyPriceUsd, 0.001)
        // 扣款日只有使用者知道,偵測不出來就別假裝
        assertNull(merged.billingDay)
    }

    @Test
    fun `the same plan name is matched for chatgpt as well`() {
        val merged = checkNotNull(merge("Plus", provider = ProviderId.CHATGPT, templates = chatgptPlans))

        assertEquals("plus", merged.planId)
        assertEquals(20.0, merged.monthlyPriceUsd, 0.001)
    }

    @Test
    fun `a bare Pro is ambiguous when the table has Pro 100 and Pro 500 siblings`() {
        // ChatGPT 只回 "Pro",三檔分不出來;寫成 Pro 200 就是猜的,所以整個不寫
        assertNull(merge("Pro", provider = ProviderId.CHATGPT, templates = chatgptProTiers))
    }

    @Test
    fun `a bare Pro still matches the old way when there are no Pro siblings`() {
        // 沒有 pro_100 / pro_500 的舊定價表:維持原本行為,照 plan_id 比到 pro 與 $200
        val merged = checkNotNull(merge("Pro", provider = ProviderId.CHATGPT, templates = chatgptPlans))

        assertEquals("pro", merged.planId)
        assertEquals(200.0, merged.monthlyPriceUsd, 0.001)
    }

    @Test
    fun `an exact tier name still matches its own tier when siblings exist`() {
        val merged = checkNotNull(merge("Pro 100", provider = ProviderId.CHATGPT, templates = chatgptProTiers))

        assertEquals("pro_100", merged.planId)
        assertEquals(100.0, merged.monthlyPriceUsd, 0.001)
    }

    @Test
    fun `matching is case-insensitive and also works through the plan id`() {
        assertEquals("max_20x", merge("max 20x")?.planId)
        // Claude 的 prettyPlanName 給的是顯示名,但認不得的等級會原樣帶著底線過來
        assertEquals("max_5x", merge("max_5x")?.planId)
        assertEquals("Max 5x", merge("max_5x")?.planName)
    }

    @Test
    fun `an unknown plan still gets a row, just without a made-up price`() {
        val merged = checkNotNull(merge("Max 50x"))

        // 使用者要的是儀表板上出現方案名;金額寧可空著讓他自己填
        assertEquals("Max 50x", merged.planName)
        assertEquals("max_50x", merged.planId)
        assertEquals(0.0, merged.monthlyPriceUsd, 0.001)
    }

    @Test
    fun `an empty detection writes nothing`() {
        assertNull(merge(""))
        assertNull(merge("   "))
    }

    @Test
    fun `a user-chosen plan is never overwritten by detection`() {
        val chosen = Subscription(
            provider = ProviderId.CLAUDE,
            planId = "max_20x",
            planName = "Max 20x",
            monthlyPriceUsd = 187.5,
            billingDay = 15
        )

        // 名字不一樣(使用者可能剛降級、也可能只是我們讀錯)一樣不碰:
        // 那一列帶著他手改過的價格與扣款日,而偵測只有一個字串
        assertNull(merge("Max 5x", existing = chosen))
        assertNull(merge("Max 20x", existing = chosen))
        assertNull(merge("Free", existing = chosen))
    }

    @Test
    fun `a plan the user deleted does not grow back on the next sync`() {
        // 刪掉那一列之後表上什麼都不剩,光看「有沒有列」跟「還沒填過」長得一模一樣。
        // 沒有這個條件,他剛按掉的方案十幾分鐘後就會自己回來,月支出總額也跟著跳回去
        assertNull(merge("Max 5x", existing = null, alreadyAutoFilled = true))

        // 而第一次(還沒填過)當然要填
        assertEquals("Max 5x", merge("Max 5x", existing = null, alreadyAutoFilled = false)?.planName)
    }

    @Test
    fun `even a zero-price row counts as the user's, because we cannot tell who wrote it`() {
        // subscriptions 表沒有「這列是誰寫的」欄位,加一欄要動 Room migration。
        // 所以規則刻意是「有列就不碰」——寧可少更新一次,也不要蓋掉使用者輸入的東西
        val manual = Subscription(
            provider = ProviderId.CLAUDE,
            planId = "custom",
            planName = "公司帳號",
            monthlyPriceUsd = 0.0,
            billingDay = null
        )

        assertNull(merge("Max 5x", existing = manual))
    }
}
