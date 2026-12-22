package com.kizakiworks.kizami.sync

import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.OAuthConfig
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.oauth.OAuthResult
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenRefresherTest {

    private val now: Instant = Instant.parse("2026-12-22T10:00:00Z")
    private val provider = ProviderId.CLAUDE
    private val config = OAuthConfig(
        clientId = "client",
        authorizeUrl = "https://example.test/authorize",
        tokenUrl = "https://example.test/token",
        redirectUri = "https://example.test/callback"
    )
    private val expiring = Credentials.OAuthToken("old", "r1", now.plusSeconds(60))
    private val fresh = Credentials.OAuthToken("new", "r2", now.plusSeconds(3600))

    private val store = ConcurrentHashMap<ProviderId, Credentials>()
    private val sent = CopyOnWriteArrayList<String>()

    /** 每次都 new 一個,跟 SyncOrchestrator 的實際用法一樣——鎖若跟著實例走,這裡就會抓到。 */
    private fun refresher(exchange: suspend () -> OAuthResult) = TokenRefresher(
        load = { store[it] },
        save = { id, credentials -> store[id] = credentials },
        exchange = { _, refreshToken ->
            sent += refreshToken
            exchange()
        }
    )

    @Test
    fun `concurrent callers spend the refresh token only once`() = runBlocking {
        store[provider] = expiring

        val results = List(8) {
            async(Dispatchers.Default) {
                refresher {
                    delay(50)
                    OAuthResult.Success(fresh)
                }.current(provider, config, now)
            }
        }.awaitAll()

        assertEquals(listOf("r1"), sent.toList())
        assertTrue(results.all { it == fresh })
    }

    @Test
    fun `a token that is still good is left alone`() = runBlocking {
        store[provider] = fresh
        assertEquals(fresh, refresher { error("should not be called") }.current(provider, config, now))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `keeps the old refresh token when the provider does not send a new one`() = runBlocking {
        store[provider] = expiring
        refresher { OAuthResult.Success(fresh.copy(refreshToken = null)) }.current(provider, config, now)
        assertEquals(fresh.copy(refreshToken = "r1"), store[provider])
    }

    @Test
    fun `a failed refresh keeps the stored credentials`() = runBlocking {
        listOf(OAuthResult.Rejected, OAuthResult.NetworkError("down"), OAuthResult.Unexpected("?")).forEach { failure ->
            store[provider] = expiring
            assertEquals(expiring, refresher { failure }.current(provider, config, now))
            assertEquals(expiring, store[provider])
        }
    }

    @Test
    fun `disconnecting during a refresh stays disconnected`() = runBlocking {
        store[provider] = expiring
        val result = refresher {
            store.remove(provider)
            OAuthResult.Success(fresh)
        }.current(provider, config, now)
        assertNull(result)
        assertNull(store[provider])
    }

    @Test
    fun `signing in again during a refresh wins over the renewed token`() = runBlocking {
        val other = Credentials.OAuthToken("other-account", "r9", now.plusSeconds(7200))
        store[provider] = expiring
        val result = refresher {
            store[provider] = other
            OAuthResult.Success(fresh)
        }.current(provider, config, now)
        assertEquals(other, result)
        assertEquals(other, store[provider])
    }

    @Test
    fun `cancelling the sync midway still stores the renewed token`() = runBlocking {
        store[provider] = expiring
        val started = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default) {
            refresher {
                started.complete(Unit)
                delay(50)
                OAuthResult.Success(fresh)
            }.current(provider, config, now)
        }
        started.await()
        job.cancel()
        job.join()
        assertEquals(fresh, store[provider])
    }
}
