package com.kizakiworks.kizami.core.data

import com.kizakiworks.kizami.core.model.PlanTemplate
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.Subscription

/**
 * connector 回報的方案等級要怎麼跟 `subscriptions` 表合併。
 *
 * 這條規則只有一句話重要:**使用者自己選過的一定贏**。他在花費分頁選方案時
 * 一併決定了月費(可能還手改過金額、設了扣款日),而偵測只知道一個名字;
 * 拿名字去覆蓋,輕則把改過的價格打回定價表的參考值,重則把 $200 的 Max 20x
 * 寫成 $0 的某個對不上的字串,然後整頁月支出總覽就開始說謊。
 *
 * 所以判斷方式是「那家有沒有列」而不是「那列是不是使用者寫的」——
 * 表上沒有欄位記得是誰寫的,而為了這件事加一欄要動 Room migration
 * (現在 version 1、沒有 fallback),代價遠大於它能換到的東西。
 * 副作用是:使用者升級方案後名字不會自己更新。那是刻意的,他升級時本來就會回來改價格。
 *
 * 第二條規則是**一家只填一次**([alreadyAutoFilled]):刪掉一列同樣是使用者的選擇,
 * 但刪掉之後表上就什麼都不剩了,單看「有沒有列」根本分不出「還沒填過」跟「他剛按掉」——
 * 少了這個條件,他在花費分頁取消的方案會在十幾分鐘後的下一次同步自己長回來。
 */
object DetectedPlan {

    /**
     * @param alreadyAutoFilled 這家先前已經自動填過(標記在 SettingsStore,不在 db)。
     * @return null = 不要寫。有列就是有列,連比都不比。
     */
    fun merge(
        provider: ProviderId,
        detectedName: String,
        existing: Subscription?,
        templates: List<PlanTemplate>,
        alreadyAutoFilled: Boolean = false
    ): Subscription? {
        if (alreadyAutoFilled || existing != null) return null
        val name = detectedName.trim().takeIf { it.isNotEmpty() } ?: return null

        // ChatGPT 只回報「Pro」,但定價表有 Pro 100 / 200 / 500 三檔;名字對不上任何一檔,
        // 寫入其中哪一檔都是猜的,所以這種情況不寫,價格與方案交給使用者自己選
        if (isAmbiguous(name, templates)) return null

        // 先比顯示名,再比 slug 化的 id:Claude 回 max_5x → prettyPlanName 給「Max 5x」,
        // 而定價表兩邊剛好一個叫 display_name 一個叫 plan_id,兩條路都認才不會漏掉
        val template = templates.firstOrNull { it.displayName.equals(name, ignoreCase = true) }
            ?: templates.firstOrNull { it.planId.equals(name.toPlanId(), ignoreCase = true) }

        return Subscription(
            provider = provider,
            planId = template?.planId ?: name.toPlanId(),
            planName = template?.displayName ?: name,
            // 對不上定價表時仍然建列,只是價格留 0:使用者要的是儀表板上出現方案名,
            // 而金額寧可空著讓他自己填,也不要我們猜一個數字混進月支出總覽
            monthlyPriceUsd = template?.monthlyUsd ?: 0.0,
            billingDay = null,
            enabled = true
        )
    }

    /**
     * 名字剛好是某個裸 plan_id(例如 "pro"),而定價表又有以它為前綴的兄弟檔(pro_100、pro_500)時,
     * 名字就分不出是哪一檔。只有「對應到一個 template 且它有兄弟檔」才算歧義;
     * 精確的顯示名(例如 "Pro 100")走的不是這條路,不受影響。
     */
    private fun isAmbiguous(name: String, templates: List<PlanTemplate>): Boolean {
        val candidate = name.toPlanId()
        return templates.any { it.planId.equals(candidate, ignoreCase = true) } &&
            templates.any { it.planId.startsWith("${candidate}_", ignoreCase = true) }
    }

    private fun String.toPlanId(): String = trim().lowercase().replace(' ', '_')
}

/**
 * 把 connector 順路帶回來的方案名寫進 `subscriptions` 表。
 *
 * 包 runCatching 是因為這只是附加價值:定價表在 assets 裡,讀不到就丟例外,
 * 而它不該連累已經抓到手的用量——背景同步會整批被記成失敗,登入流程會卡在關不掉的視窗。
 * 偵測不到方案名的下場只是「跟以前一樣要自己選」。
 */
suspend fun DataGraph.recordDetectedPlan(provider: ProviderId, detectedName: String) {
    runCatching {
        val alreadyAutoFilled = provider in settings.autoFilledPlans()
        val existing = subscriptions.all().firstOrNull { it.provider == provider }

        DetectedPlan.merge(
            provider = provider,
            detectedName = detectedName,
            existing = existing,
            templates = pricing.plansFor(provider),
            alreadyAutoFilled = alreadyAutoFilled
        )?.let { subscriptions.upsert(it) }

        // 這家已經輪過一次就不必再記(每次同步都寫 DataStore 是白費的磁碟寫入)。
        // 反過來說,即使這次因為使用者早就自己選了而沒寫入,也算輪過——
        // 否則他哪天把那列刪掉,偵測又會把它填回來
        if (!alreadyAutoFilled) settings.markPlanAutoFilled(provider)
    }
}
