package com.kizakiworks.kizami.connector.gemini

import com.kizakiworks.kizami.connector.api.KeyType
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `retrieveUserQuotaSummary` 的 parser。
 *
 * ⚠ fixture 的形狀來自第三方逆向(robinebers/openusage 的測試資料),**不是我們自己用真帳號抓的樣本**。
 * 所以這份測試證明的是「照那份文件寫的 parser 內部自洽、而且對不認得的東西保持空白」,
 * 證明不了對方真的長這樣。數值都是捏的。
 */
class GeminiQuotaParserTest {

    private val fetchedAt: Instant = Instant.parse("2026-10-21T10:00:00Z")

    private val full = """
        {"groups":[
          {"displayName":"Gemini 4 Argon","buckets":[
            {"bucketId":"gemini-argon-wtu-weekly","window":"weekly","remainingFraction":0.6,"resetTime":"2026-10-27T08:00:00Z"}]},
          {"displayName":"Claude and other models","buckets":[
            {"bucketId":"3p-weekly","window":"weekly","remainingFraction":1,"resetTime":"2026-10-26T07:00:00Z"},
            {"bucketId":"3p-5h","window":"5h","remainingFraction":0.4,"resetTime":"2026-10-21T15:30:00Z"}]},
          {"displayName":"Gemini models","buckets":[
            {"bucketId":"gemini-5h","window":"5h","remainingFraction":0.75,"resetTime":"2026-10-21T16:00:00Z"},
            {"bucketId":"gemini-weekly","window":"weekly","remainingFraction":0.9,"resetTime":"2026-10-26T07:00:00Z"}]}
        ]}
    """.trimIndent()

    @Test
    fun `reads the four shared pool windows as used percent, with resets`() {
        val snaps = GeminiQuotaParser.parse(listOf(full), fetchedAt, planName = "Pro")!!

        // 順序固定:Gemini 5h、Gemini 週、Claude 5h、Claude 週
        assertEquals(4, snaps.size)
        val g5 = snaps[0]
        assertEquals(WindowType.FIVE_HOUR, g5.windowType)
        assertNull(g5.scope)
        assertEquals(25.0f, g5.utilizationPct!!, 0.01f) // remaining 0.75 → used 25%
        assertEquals(Instant.parse("2026-10-21T16:00:00Z"), g5.resetsAt)
        assertEquals("Pro", g5.planName)

        val gw = snaps[1]
        assertEquals(WindowType.WEEKLY, gw.windowType)
        assertEquals(10.0f, gw.utilizationPct!!, 0.01f)

        val c5 = snaps[2]
        assertEquals("claude", c5.scope)
        assertEquals(60.0f, c5.utilizationPct!!, 0.01f)
        assertNull(c5.planName)

        assertEquals(0.0f, snaps[3].utilizationPct!!, 0.01f) // remaining 1 → used 0
    }

    @Test
    fun `accepts the response envelope too`() {
        val wrapped = """{"response":$full}"""
        assertEquals(
            GeminiQuotaParser.parse(listOf(full), fetchedAt),
            GeminiQuotaParser.parse(listOf(wrapped), fetchedAt)
        )
    }

    @Test
    fun `bucket without a fraction is dropped, never filled with 0 or 100`() {
        val body = """{"groups":[{"buckets":[
            {"bucketId":"gemini-5h","resetTime":"2026-10-21T16:00:00Z"},
            {"bucketId":"gemini-weekly","remainingFraction":0.5}]}]}"""
        val snaps = GeminiQuotaParser.parse(listOf(body), fetchedAt)!!
        assertEquals(1, snaps.size)
        assertEquals(WindowType.WEEKLY, snaps.single().windowType)
        assertNull(snaps.single().resetsAt) // 沒給重置時間就空白,不猜
    }

    @Test
    fun `malformed buckets do not void the rest`() {
        val body = """{"groups":[{"buckets":[
            "junk",
            {"bucketId":"3p-5h","remainingFraction":"lots"},
            {"bucketId":"gemini-5h","remainingFraction":0.25}]}]}"""
        val snaps = GeminiQuotaParser.parse(listOf(body), fetchedAt)!!
        assertEquals(1, snaps.size)
        assertEquals(75.0f, snaps.single().utilizationPct!!, 0.01f)
    }

    @Test
    fun `unknown or missing bucket ids are skipped and never pooled by display name`() {
        val body = """{"groups":[{"displayName":"Gemini models","buckets":[
            {"bucketId":"gemini-image-5h","displayName":"Session","window":"5h","remainingFraction":0.1},
            {"displayName":"Session","window":"5h","remainingFraction":0.2},
            {"bucketId":"gemini-5h","remainingFraction":0.75}]}]}"""
        val snaps = GeminiQuotaParser.parse(listOf(body), fetchedAt)!!
        assertEquals(1, snaps.size)
        assertEquals(25.0f, snaps.single().utilizationPct!!, 0.01f)
    }

    @Test
    fun `the argon group never feeds the shared pools`() {
        val body = """{"groups":[{"displayName":"Gemini 4 Argon","buckets":[
            {"bucketId":"gemini-weekly","remainingFraction":0.0}]}]}"""
        assertEquals(emptyList<Any>(), GeminiQuotaParser.parse(listOf(body), fetchedAt))
    }

    @Test
    fun `out of range fractions are clamped`() {
        val body = """{"groups":[{"buckets":[{"bucketId":"gemini-5h","remainingFraction":1.7}]}]}"""
        assertEquals(0.0f, GeminiQuotaParser.parse(listOf(body), fetchedAt)!!.single().utilizationPct!!, 0.01f)
    }

    @Test
    fun `unrecognised shapes are null, not guessed numbers`() {
        assertNull(GeminiQuotaParser.parse(listOf("not json"), fetchedAt))
        assertNull(GeminiQuotaParser.parse(listOf("{}"), fetchedAt))
        assertNull(GeminiQuotaParser.parse(listOf("""{"response":{}}"""), fetchedAt))
        assertNull(GeminiQuotaParser.parse(listOf("""{"models":{"gemini-pro":{"quotaInfo":{"remainingFraction":0.5}}}}"""), fetchedAt))
        assertNull(GeminiQuotaParser.parse(emptyList(), fetchedAt))
    }

    @Test
    fun `groups present but empty is a real answer with nothing in it`() {
        assertEquals(emptyList<Any>(), GeminiQuotaParser.parse(listOf("""{"groups":[]}"""), fetchedAt))
    }

    @Test
    fun `two hosts merge by bucket id with the first answer winning`() {
        val prod = """{"groups":[{"buckets":[{"bucketId":"3p-5h","remainingFraction":0.4}]}]}"""
        val daily = """{"groups":[{"buckets":[
            {"bucketId":"3p-5h","remainingFraction":0.0},
            {"bucketId":"gemini-5h","remainingFraction":0.5}]}]}"""
        val snaps = GeminiQuotaParser.parse(listOf(prod, daily), fetchedAt)!!
        assertEquals(2, snaps.size)
        assertEquals(50.0f, snaps[0].utilizationPct!!, 0.01f) // gemini-5h 只有 daily 有
        assertEquals(60.0f, snaps[1].utilizationPct!!, 0.01f) // 3p-5h prod 贏
    }

    @Test
    fun `completeness needs all four shared pool buckets with a usable fraction`() {
        assertTrue(GeminiQuotaParser.isComplete(full))
        assertFalse(GeminiQuotaParser.isComplete("""{"groups":[{"buckets":[{"bucketId":"3p-5h","remainingFraction":0.4}]}]}"""))
        assertFalse(GeminiQuotaParser.isComplete("garbage"))
    }

    @Test
    fun `diagnostics list every bucket with the raw fraction string, the stored used pct and the group it came from`() {
        val body = """{"groups":[
          {"displayName":"Gemini models","buckets":[
            {"bucketId":"gemini-5h","displayName":"Five Hour Limit","window":"5h","remainingFraction":0.95,"resetTime":"2026-10-22T09:00:00Z"},
            {"bucketId":"gemini-weekly","window":"weekly","remainingFraction":0.9733333,"resetTime":"2026-10-25T07:00:00Z"}]},
          {"displayName":"Claude and GPT models","buckets":[
            {"bucketId":"3p-5h","remainingFraction":1}]}
        ]}"""
        val parsed = GeminiQuotaParser.parseDetailed(listOf(GeminiQuotaParser.HostBody("prod", body)), fetchedAt)!!

        assertEquals(3, parsed.snapshots.size)
        assertEquals(3, parsed.buckets.size)
        val g5 = parsed.buckets[0]
        assertEquals("gemini-5h", g5.bucketId)
        assertEquals("Gemini models", g5.groupName)
        assertEquals("Five Hour Limit", g5.bucketName)
        assertEquals("5h", g5.window)
        assertEquals("0.95", g5.remainingFractionRaw)
        assertEquals(5.0f, g5.usedPct!!, 0.001f)
        assertEquals("2026-10-22T09:00:00Z", g5.resetTimeRaw)
        assertEquals("prod", g5.host)
        assertTrue(g5.stored)

        // 原字串不被四捨五入:存的是 2.7,診斷仍看得到 0.9733333
        val gw = parsed.buckets[1]
        assertEquals("0.9733333", gw.remainingFractionRaw)
        assertEquals(2.7f, gw.usedPct!!, 0.001f)
        assertEquals(2.7f, parsed.snapshots[1].utilizationPct!!, 0.001f)

        // 整數型的 fraction 也保留原樣
        assertEquals("1", parsed.buckets[2].remainingFractionRaw)
        assertEquals(0.0f, parsed.buckets[2].usedPct!!, 0.001f)
    }

    @Test
    fun `diagnostics expose host disagreement - the losing duplicate and unknown or argon buckets are listed but not stored`() {
        val prod = """{"groups":[{"displayName":"Gemini models","buckets":[
            {"bucketId":"gemini-5h","remainingFraction":0.95}]}]}"""
        val daily = """{"groups":[
            {"displayName":"Gemini models","buckets":[
              {"bucketId":"gemini-5h","remainingFraction":1.0},
              {"bucketId":"gemini-weekly","remainingFraction":0.97},
              {"bucketId":"gemini-image-5h","remainingFraction":0.2}]},
            {"displayName":"Gemini 4 Argon","buckets":[
              {"bucketId":"gemini-argon-wtu-weekly","window":"weekly","remainingFraction":0.6}]}]}"""
        val parsed = GeminiQuotaParser.parseDetailed(
            listOf(GeminiQuotaParser.HostBody("prod", prod), GeminiQuotaParser.HostBody("daily", daily)),
            fetchedAt
        )!!

        // 存進去的只有 prod 的 5h 與 daily 補上的 weekly
        assertEquals(2, parsed.snapshots.size)
        assertEquals(5.0f, parsed.snapshots[0].utilizationPct!!, 0.001f)
        assertEquals(3.0f, parsed.snapshots[1].utilizationPct!!, 0.001f)

        assertEquals(
            listOf(
                Triple("gemini-5h", "prod", true),
                Triple("gemini-5h", "daily", false),
                Triple("gemini-weekly", "daily", true),
                Triple("gemini-image-5h", "daily", false),
                Triple("gemini-argon-wtu-weekly", "daily", false)
            ),
            parsed.buckets.map { Triple(it.bucketId, it.host, it.stored) }
        )
        // 沒被採用的 daily 重複項仍然把它自己的數字攤出來,對照才看得到 prod 與 daily 不一致
        assertEquals("1.0", parsed.buckets[1].remainingFractionRaw)
        assertEquals(0.0f, parsed.buckets[1].usedPct!!, 0.001f)
    }

    @Test
    fun `a bucket without a usable fraction is listed with null numbers and never stored, a later duplicate may take its id`() {
        val first = """{"groups":[{"buckets":[
            {"bucketId":"gemini-5h","remainingFraction":"lots"},
            {"bucketId":"gemini-weekly"}]}]}"""
        val second = """{"groups":[{"buckets":[{"bucketId":"gemini-5h","remainingFraction":0.5}]}]}"""
        val parsed = GeminiQuotaParser.parseDetailed(
            listOf(GeminiQuotaParser.HostBody("prod", first), GeminiQuotaParser.HostBody("daily", second)),
            fetchedAt
        )!!

        assertEquals(1, parsed.snapshots.size)
        val bad = parsed.buckets[0]
        assertNull(bad.remainingFractionRaw)
        assertNull(bad.usedPct)
        assertFalse(bad.stored)
        assertNull(parsed.buckets[1].remainingFractionRaw)
        assertTrue(parsed.buckets[2].stored)
        assertEquals("daily", parsed.buckets[2].host)
    }

    @Test
    fun `unrecognised body gives no diagnostics either`() {
        assertNull(GeminiQuotaParser.parseDetailed(listOf(GeminiQuotaParser.HostBody("prod", "garbage")), fetchedAt))
    }

    @Test
    fun `parse and parseDetailed agree on the stored snapshots`() {
        assertEquals(
            GeminiQuotaParser.parse(listOf(full), fetchedAt, "Pro"),
            GeminiQuotaParser.parseDetailed(listOf(GeminiQuotaParser.HostBody("prod", full)), fetchedAt, "Pro")!!.snapshots
        )
    }

    @Test
    fun `plan name prefers the paid tier and normalises`() {
        assertEquals(
            "Ultra",
            GeminiQuotaParser.planName("""{"paidTier":{"id":"x","name":"Google AI Ultra"},"currentTier":{"name":"Free"}}""")
        )
        assertEquals("Pro", GeminiQuotaParser.planName("""{"currentTier":{"name":"Gemini Pro Plan"}}"""))
        assertNotNull(GeminiQuotaParser.planName("""{"currentTier":{"name":"Something Else"}}"""))
        assertNull(GeminiQuotaParser.planName("""{"allowedTiers":[]}"""))
        assertNull(GeminiQuotaParser.planName("nope"))
    }
}

/**
 * 結構診斷的測試獨立成一個類別:[GeminiQuotaParserTest] 已接近 detekt 的函式數門檻。
 */
class GeminiResponseShapeTest {

    private val fetchedAt: Instant = Instant.parse("2026-10-21T10:00:00Z")

    private val full = """
        {"groups":[
          {"displayName":"Gemini 4 Argon","buckets":[
            {"bucketId":"gemini-argon-wtu-weekly","window":"weekly","remainingFraction":0.6,"resetTime":"2026-10-27T08:00:00Z"}]},
          {"displayName":"Claude and other models","buckets":[
            {"bucketId":"3p-weekly","window":"weekly","remainingFraction":1,"resetTime":"2026-10-26T07:00:00Z"},
            {"bucketId":"3p-5h","window":"5h","remainingFraction":0.4,"resetTime":"2026-10-21T15:30:00Z"}]},
          {"displayName":"Gemini models","buckets":[
            {"bucketId":"gemini-5h","window":"5h","remainingFraction":0.75,"resetTime":"2026-10-21T16:00:00Z"},
            {"bucketId":"gemini-weekly","window":"weekly","remainingFraction":0.9,"resetTime":"2026-10-26T07:00:00Z"}]}
        ]}
    """.trimIndent()

    // ---- 結構診斷(shapeOf)----
    // 形狀診斷的前提是「絕不把值帶出去」與「絕不丟例外」;下面每一條都在守這兩件事或計數的正確性。

    @Test
    fun `skeleton never shows values or key names of unknown fields`() {
        val body = """
            {"groups":[{"displayName":"Gemini models","buckets":[
              {"bucketId":"gemini-5h","window":"5h","remainingFraction":0.75,"resetTime":"2026-10-21T16:00:00Z",
               "account":{"email":"fake.user@example.com","projectId":"fake-project-999"}}]}],
             "debug":{"note":"fake-secret-xyz"}}
        """.trimIndent()
        val shape = GeminiQuotaParser.shapeOf(body)
        assertFalse(shape.skeleton.contains("fake.user@example.com"))
        assertFalse(shape.skeleton.contains("fake-project-999"))
        assertFalse(shape.skeleton.contains("fake-secret-xyz"))
        // 未知的 key 名也遮掉——key 本身可能就是識別資訊
        assertFalse(shape.skeleton.contains("projectId"))
        assertFalse(shape.skeleton.contains("email"))
        // 五個已知欄位的原值照常露出,其餘值是型別標記
        assertTrue(shape.skeleton.contains("\"gemini-5h\""))
        assertTrue(shape.skeleton.contains("0.75"))
        assertTrue(shape.skeleton.contains("<str "))
    }

    @Test
    fun `non-object groups are counted instead of silently vanishing`() {
        val body = """{"groups":["junk",42,{"displayName":"Gemini models","buckets":[{"bucketId":"gemini-5h","remainingFraction":0.5}]}]}"""
        val shape = GeminiQuotaParser.shapeOf(body)
        assertEquals(3, shape.groupCount)
        assertEquals(2, shape.nonObjectGroups)
        assertEquals(1, shape.groups.size)
        assertEquals(0, shape.nonArrayBucketGroups)
    }

    @Test
    fun `a group whose buckets is an object instead of an array is counted`() {
        val body = """{"groups":[{"displayName":"Gemini models","buckets":{"bucketId":"gemini-5h","remainingFraction":0.5}}]}"""
        val shape = GeminiQuotaParser.shapeOf(body)
        assertEquals(1, shape.nonArrayBucketGroups)
        assertEquals(0, shape.groups.single().bucketCount)
        // 池確實在回應裡、只是 parser 讀不到——geminiPoolSeen 照實回報這一點
        assertTrue(shape.geminiPoolSeen)
        assertTrue(GeminiQuotaParser.parse(listOf(body), fetchedAt)!!.isEmpty())
    }

    @Test
    fun `a body that is not JSON gives an empty shape and does not throw`() {
        for (body in listOf("", "not json <<<", "[1,2", "42")) {
            val shape = GeminiQuotaParser.shapeOf(body)
            assertEquals(0, shape.groupCount)
            assertTrue(shape.rootKeys.isEmpty())
            assertFalse(shape.geminiPoolSeen)
        }
        assertEquals("", GeminiQuotaParser.shapeOf("not json <<<").skeleton)
    }

    @Test
    fun `gemini pool seen only when a gemini bucket is in the response`() {
        assertTrue(GeminiQuotaParser.shapeOf(full).geminiPoolSeen)
        val claudeOnly = """{"groups":[{"displayName":"Claude and other models","buckets":[
            {"bucketId":"3p-5h","window":"5h","remainingFraction":0.4},
            {"bucketId":"3p-weekly","window":"weekly","remainingFraction":1}]}]}"""
        assertFalse(GeminiQuotaParser.shapeOf(claudeOnly).geminiPoolSeen)
    }

    @Test
    fun `shape follows the same response wrapper lookup as the parser`() {
        val wrapped = """{"response":{"groups":[{"displayName":"Gemini models","buckets":[]}]}}"""
        val shape = GeminiQuotaParser.shapeOf(wrapped)
        assertEquals(listOf(KeyType("response", "obj")), shape.rootKeys)
        assertEquals(listOf(KeyType("groups", "arr")), shape.responseKeys)
        assertEquals(1, shape.groupCount)
    }

    @Test
    fun `group summary lists the bucket keys that actually appeared`() {
        val shape = GeminiQuotaParser.shapeOf(full)
        assertEquals(3, shape.groups.size)
        val geminiGroup = shape.groups[2]
        assertEquals("Gemini models", geminiGroup.displayName)
        assertEquals(2, geminiGroup.bucketCount)
        assertEquals(listOf("bucketId", "window", "remainingFraction", "resetTime"), geminiGroup.bucketKeys)
    }

    @Test
    fun `skeleton is capped and says so when truncated`() {
        val many = (1..200).joinToString(",") { """{"displayName":"G$it","buckets":[{"bucketId":"b$it","remainingFraction":0.1}]}""" }
        val shape = GeminiQuotaParser.shapeOf("""{"groups":[$many]}""")
        assertTrue(shape.skeleton.endsWith("…(截斷)"))
        assertTrue(shape.skeleton.length <= 1500 + "…(截斷)".length)
    }
}
