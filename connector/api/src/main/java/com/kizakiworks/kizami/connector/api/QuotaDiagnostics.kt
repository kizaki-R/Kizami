package com.kizakiworks.kizami.connector.api

import java.time.Instant
import kotlinx.coroutines.flow.StateFlow

/**
 * 「parser 從回應裡到底讀到了什麼」——給詳情頁的診斷區塊用。
 *
 * 為什麼存在:Gemini 的回應形狀來自第三方逆向、不是實際抓到的真樣本。
 * 儀表板上的數字跟官方畫面對不起來時,光看換算後的百分比分不出是「讀錯欄位」還是
 * 「對方本來就回那個值」——所以要把**原始值**攤出來給人對照。
 *
 * 只放數字與 bucket 名稱,**絕不**放 token、e-mail、project id 或整份回應原文
 * (家規:憑證與帳號識別不進 log、不離開裝置)。而且只活在記憶體:
 * 行程一死就沒了,UI 要誠實顯示「尚無診斷資料」,不要拿舊值充數。
 */
data class QuotaDiagnostics(
    /** 這份診斷對應的那次抓取時間,UI 要顯示出來,讓人知道它有多舊。 */
    val fetchedAt: Instant,
    /** 有回 2xx 的 host 標籤(`prod` / `daily`),依詢問順序。兩個都在 = prod 沒帶齊、有合併。 */
    val hosts: List<String>,
    val buckets: List<QuotaBucketDiagnostic>,
    /**
     * 每個 host 回應的**結構**(不含任何值,只有型別與骨架)。
     * 用來分辨「回應裡沒有那個池」與「結構改了、parser 靜默丟掉」——bucket 清單看不出後者。
     * 有預設值,既有的建構式呼叫端不必改。
     */
    val shapes: List<ResponseShape> = emptyList()
)

/**
 * 一份回應的結構快照。**不含任何值**,只有 key 名稱、JSON 型別、計數,
 * 以及只保留五個額度欄位與 description 原值的骨架字串(其他值一律換成型別標記)。
 *
 * key 名稱只放已知的結構性名稱,其餘遮成 `<key>`——key 本身也可能是識別資訊
 * (例如把 e-mail 當 key 的回應),寧可少看一個名字,也不讓它離開解析器。
 */
data class ResponseShape(
    /** 哪個 host 回的(`prod` / `daily`);[GeminiQuotaParser.shapeOf] 本身不知道 host,由 connector 補上。 */
    val host: String = "",
    /** 根層的 key 與型別。 */
    val rootKeys: List<KeyType>,
    /** `response` 物件的 key 與型別;沒有 `response` 物件時為 null。 */
    val responseKeys: List<KeyType>?,
    /** groups 陣列的長度;根本找不到 groups 時為 0。 */
    val groupCount: Int,
    /** groups 陣列裡不是 object 的元素數——parser 會靜默丟掉它們。 */
    val nonObjectGroups: Int,
    /** `buckets` 缺席或不是陣列的 group 數——parser 會把這些 group 當成空的。 */
    val nonArrayBucketGroups: Int,
    val groups: List<GroupShape>,
    /** 整份回應(任何層級)是否出現過 gemini-5h / gemini-weekly / argon 的 bucketId。 */
    val geminiPoolSeen: Boolean,
    /** 骨架:所有值換成型別標記,只保留五個額度欄位與 description 的原值,總長約 1500 字。 */
    val skeleton: String
)

/** 一個 group 的摘要。[displayName] 是原值(已知欄位)。 */
data class GroupShape(
    val displayName: String?,
    val bucketCount: Int,
    /** 所有 bucket 物件出現過的 key(去重,遮罩規則同 [ResponseShape])。 */
    val bucketKeys: List<String>
)

/** 一個 key 與它的 JSON 型別(`obj` / `arr` / `str` / `num` / `bool` / `null`)。 */
data class KeyType(val key: String, val type: String)

/**
 * 回應裡的一個 bucket,以及我們怎麼處置它。
 *
 * @param remainingFractionRaw 對方給的原字串(例 `0.95`、`1`),**不四捨五入**;缺或型別不對 = null
 * @param usedPct 由 [remainingFractionRaw] 換算出的已用 %(跟存進資料庫的同一條公式);沒有 fraction 就是 null
 * @param stored 這個 bucket 是否就是被存進資料庫、顯示在畫面上的那一筆。
 *   false = 不認得的 bucketId、被 prod 先到先贏蓋掉的 daily 重複項、或 Argon 那組——
 *   特別列出來,因為「兩個 host 對同一個 bucket 說法不同」正是要查的事。
 */
data class QuotaBucketDiagnostic(
    val bucketId: String?,
    val groupName: String?,
    val bucketName: String?,
    val window: String?,
    val remainingFractionRaw: String?,
    val usedPct: Float?,
    val resetTimeRaw: String?,
    val host: String,
    val stored: Boolean
)

/** 有診斷資料可給的 connector 實作這個。feature 層只認這個介面,不認具體 connector。 */
interface DiagnosticsSource {
    /** null = 這個行程還沒抓過(或抓到的東西認不得)。 */
    val diagnostics: StateFlow<QuotaDiagnostics?>
}
