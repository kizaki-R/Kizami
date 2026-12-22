package com.kizakiworks.kizami.core.data

import com.kizakiworks.kizami.core.model.UsageDisplay
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 備份檔的格式契約。
 *
 * 最重要的一條是最後那個測試:**憑證不能出現在備份裡**。
 * 這不是效能或整潔問題,是使用者把備份檔傳到雲端硬碟時會不會外洩 token 的問題。
 */
class BackupFileTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun sample() = BackupFile(
        exportedAt = "2026-07-28T10:00:00Z",
        settings = SettingsDto(
            syncMinutes = 30,
            wifiOnly = true,
            theme = "OBSIDIAN",
            notify80 = true,
            notify95 = false,
            enabledProviders = listOf("claude", "chatgpt"),
            providerOrder = listOf("claude", "chatgpt", "grok")
        ),
        subscriptions = listOf(
            SubscriptionDto("claude", "max_5x", "Max 5x", 100.0, 15, "USD", true)
        ),
        snapshots = listOf(
            SnapshotDto("claude", "FIVE_HOUR", null, 62.4f, null, null, "PERCENT", null, 1_700_000_000_000, 1_699_999_000_000, "AUTO")
        ),
        manualEntries = listOf(
            ManualEntryDto("gemini", "FIVE_HOUR", 40f, null, null, 1_699_999_000_000)
        )
    )

    @Test
    fun `survives a round trip unchanged`() {
        val encoded = json.encodeToString(BackupFile.serializer(), sample())
        val decoded = json.decodeFromString(BackupFile.serializer(), encoded)
        assertEquals(sample(), decoded)
    }

    @Test
    fun `uses snake_case keys so the file is readable by a human`() {
        val encoded = json.encodeToString(BackupFile.serializer(), sample())
        assertTrue(encoded.contains("\"schema_version\""))
        assertTrue(encoded.contains("\"monthly_price_usd\""))
        assertTrue(encoded.contains("\"manual_entries\""))
    }

    @Test
    fun `tolerates a file written by a newer build with extra keys`() {
        val forwardCompatible = """
            {
              "schema_version": 1,
              "exported_at": "2026-07-28T10:00:00Z",
              "something_from_the_future": {"a": 1},
              "subscriptions": [
                {"provider":"claude","plan_id":"pro","plan_name":"Pro","monthly_price_usd":20.0,
                 "billing_day":null,"currency":"USD","enabled":true,"new_field":"ignored"}
              ]
            }
        """.trimIndent()

        val decoded = json.decodeFromString(BackupFile.serializer(), forwardCompatible)
        assertEquals(1, decoded.subscriptions.size)
        assertEquals("Pro", decoded.subscriptions.first().planName)
        assertNull(decoded.settings)
    }

    @Test
    fun `never carries credentials`() {
        val encoded = json.encodeToString(BackupFile.serializer(), sample()).lowercase()
        assertFalse(encoded.contains("token"))
        assertFalse(encoded.contains("cookie"))
        assertFalse(encoded.contains("api_key"))
        assertFalse(encoded.contains("secret"))
        // 而且明著標出來,讓看到檔案的人知道這裡面沒有憑證
        assertTrue(encoded.contains("\"contains_credentials\":false"))
    }

    @Test
    fun `a backup written before usage_display existed still decodes`() {
        val old = """
            {"schema_version":1,"exported_at":"2026-07-28T10:00:00Z",
             "settings":{"sync_minutes":30,"wifi_only":false,"theme":"OBSIDIAN","notify_80":true,
             "notify_95":true,"enabled_providers":["claude"],"provider_order":["claude"]}}
        """.trimIndent()
        val decoded = json.decodeFromString(BackupFile.serializer(), old)
        assertNull(decoded.settings!!.usageDisplay)
        assertNull(decoded.settings!!.notifyReset)
        assertNull(decoded.settings!!.notifyBilling)
        assertNull(decoded.settings!!.keepAlive)
    }

    @Test
    fun `reset, billing and keep alive switches round trip`() {
        val file = sample().copy(
            settings = sample().settings!!.copy(notifyReset = true, notifyBilling = false, keepAlive = false)
        )
        val decoded = json.decodeFromString(BackupFile.serializer(), json.encodeToString(BackupFile.serializer(), file))
        assertEquals(file, decoded)
    }

    @Test
    fun `usage_display round trips as its enum name`() {
        val file = sample().copy(settings = sample().settings!!.copy(usageDisplay = "REMAINING"))
        val encoded = json.encodeToString(BackupFile.serializer(), file)
        // 這個測試檔的 Json 沒有 prettyPrint,輸出是緊湊格式(冒號後沒有空格);和上面 contains_credentials 的斷言同一個寫法
        assertTrue(encoded.contains("\"usage_display\":\"REMAINING\""))
        assertEquals("REMAINING", json.decodeFromString(BackupFile.serializer(), encoded).settings!!.usageDisplay)
    }

    @Test
    fun `an unknown usage_display value still decodes and falls back to USED`() {
        val raw = """
            {"schema_version":1,"exported_at":"2026-07-28T10:00:00Z",
             "settings":{"sync_minutes":30,"wifi_only":false,"theme":"OBSIDIAN","notify_80":true,
             "notify_95":true,"enabled_providers":["claude"],"provider_order":["claude"],
             "usage_display":"SOMETHING_FROM_THE_FUTURE"}}
        """.trimIndent()
        val decoded = json.decodeFromString(BackupFile.serializer(), raw)
        // DTO 層不挑食(String),真正的容錯在 UsageDisplay.fromStored——匯入失敗比預設值更糟
        assertEquals("SOMETHING_FROM_THE_FUTURE", decoded.settings!!.usageDisplay)
        assertEquals(UsageDisplay.USED, UsageDisplay.fromStored(decoded.settings!!.usageDisplay))
    }

    @Test
    fun `an explicit null usage_display decodes as null`() {
        val raw = """
            {"schema_version":1,"exported_at":"2026-07-28T10:00:00Z",
             "settings":{"sync_minutes":30,"wifi_only":false,"theme":"OBSIDIAN","notify_80":true,
             "notify_95":true,"enabled_providers":["claude"],"provider_order":["claude"],
             "usage_display":null}}
        """.trimIndent()
        assertNull(json.decodeFromString(BackupFile.serializer(), raw).settings!!.usageDisplay)
    }
}
