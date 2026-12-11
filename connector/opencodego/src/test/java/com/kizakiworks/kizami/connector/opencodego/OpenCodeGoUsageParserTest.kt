package com.kizakiworks.kizami.connector.opencodego

import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OpenCodeGoUsageParserTest {

    private val fetchedAt: Instant = Instant.parse("2026-12-11T04:00:00Z")

    // 官方文件的範例回應
    private val documented = """
        {"usage":{
          "rolling":{"status":"ok","percent":30,"resetsAt":"2026-11-21T15:00:00.000Z"},
          "weekly":{"status":"rate-limited","percent":100,"resetsAt":"2026-11-23T00:00:00.000Z"},
          "monthly":{"status":"ok","percent":50,"resetsAt":"2026-12-01T00:00:00.000Z"}
        }}
    """.trimIndent()

    @Test
    fun `parses the three documented meters`() {
        val snapshots = checkNotNull(OpenCodeGoUsageParser.parse(documented, fetchedAt))
        assertEquals(
            listOf(WindowType.FIVE_HOUR, WindowType.WEEKLY, WindowType.MONTHLY),
            snapshots.map { it.windowType }
        )
        assertEquals(listOf(30f, 100f, 50f), snapshots.map { it.utilizationPct })
        assertEquals(Instant.parse("2026-11-23T00:00:00Z"), snapshots[1].resetsAt)
        assertEquals("Go", snapshots[0].planName)
    }

    @Test
    fun `an idle five hour window has no reset time because the documented value is just now plus five hours`() {
        val body = """{"usage":{"rolling":{"status":"ok","percent":0,"resetsAt":"2026-12-11T09:00:00.000Z"},""" +
            """"weekly":{"status":"ok","percent":4,"resetsAt":"2026-12-14T00:00:00.000Z"}}}"""
        val snapshots = checkNotNull(OpenCodeGoUsageParser.parse(body, fetchedAt))
        assertNull(snapshots.single { it.windowType == WindowType.FIVE_HOUR }.resetsAt)
        assertNotNull(snapshots.single { it.windowType == WindowType.WEEKLY }.resetsAt)
    }

    @Test
    fun `a started five hour window keeps its reset time`() {
        val body = """{"usage":{"rolling":{"status":"ok","percent":12,"resetsAt":"2026-12-11T07:30:00.000Z"}}}"""
        val snapshot = checkNotNull(OpenCodeGoUsageParser.parse(body, fetchedAt)).single()
        assertEquals(Instant.parse("2026-12-11T07:30:00Z"), snapshot.resetsAt)
    }

    @Test
    fun `percent is clamped into 0 to 100`() {
        val body = """{"usage":{"weekly":{"status":"ok","percent":140,"resetsAt":"2026-12-14T00:00:00.000Z"}}}"""
        assertEquals(100f, checkNotNull(OpenCodeGoUsageParser.parse(body, fetchedAt)).single().utilizationPct)
    }

    @Test
    fun `an unrecognised shape returns null instead of guessing`() {
        assertNull(OpenCodeGoUsageParser.parse("""{"limits":[]}""", fetchedAt))
        assertNull(OpenCodeGoUsageParser.parse("""{"usage":{}}""", fetchedAt))
        assertNull(OpenCodeGoUsageParser.parse("""{"usage":{"weekly":{"status":"ok","percent":"lots"}}}""", fetchedAt))
        assertNull(OpenCodeGoUsageParser.parse("not json", fetchedAt))
    }
}
