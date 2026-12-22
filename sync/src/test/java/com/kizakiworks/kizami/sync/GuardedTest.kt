package com.kizakiworks.kizami.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GuardedTest {

    @Test
    fun `one provider blowing up does not take the others down`() = runBlocking {
        val results = coroutineScope {
            listOf("a", "boom", "c").map { name ->
                async { guarded(onError = { "failed" }) { if (name == "boom") error("db") else name } }
            }.awaitAll()
        }
        assertEquals(listOf("a", "failed", "c"), results)
    }

    @Test
    fun `cancellation is passed on instead of being reported as a failure`() {
        assertThrows(CancellationException::class.java) {
            runBlocking { guarded(onError = { "failed" }) { throw CancellationException("stop") } }
        }
    }
}
