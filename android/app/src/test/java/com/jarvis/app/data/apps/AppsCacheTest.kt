package com.jarvis.app.data.apps

import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The app list is re-read on every menu open, which is the difference that matters
 * between this and the slash-menu cache above it. The server holds its registry in
 * memory and refills it only when the agent reconnects, so an empty answer is a
 * temporary truth that must never be kept, and a network failure is not an answer at
 * all and must never overwrite one.
 */
class AppsCacheTest {

    private val memory = AppDto(
        ns = "memory",
        name = "Memory",
        entries = listOf(AppEntryDto(id = "list", method = "GET", params = listOf("path"))),
    )

    private class FakeAppsApi(vararg outcomes: NetworkOutcome<List<AppDto>>) : AppsApi {
        private val queued = outcomes.toMutableList()
        var calls = 0
            private set

        override suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<AppDto>> {
            calls++
            return if (queued.size > 1) queued.removeAt(0) else queued.first()
        }
    }

    @Test
    fun `a successful refresh returns what the agent declared`() = runTest {
        val cache = AppsCache(FakeAppsApi(NetworkOutcome.Success(listOf(memory))))

        assertEquals(listOf(memory), cache.refresh("https://hub.example", "tok"))
    }

    @Test
    fun `every refresh hits the network - the list is never served from memory alone`() = runTest {
        val api = FakeAppsApi(NetworkOutcome.Success(listOf(memory)))
        val cache = AppsCache(api)

        cache.refresh("https://hub.example", "tok")
        cache.refresh("https://hub.example", "tok")
        cache.refresh("https://hub.example", "tok")

        assertEquals(3, api.calls)
    }

    @Test
    fun `an empty success replaces a previous list, because the registry really is empty`() = runTest {
        val api = FakeAppsApi(
            NetworkOutcome.Success(listOf(memory)),
            NetworkOutcome.Success(emptyList()),
        )
        val cache = AppsCache(api)

        cache.refresh("https://hub.example", "tok")

        assertEquals(emptyList<AppDto>(), cache.refresh("https://hub.example", "tok"))
    }

    @Test
    fun `a failed refresh keeps the last good list rather than blanking the screen`() = runTest {
        val api = FakeAppsApi(
            NetworkOutcome.Success(listOf(memory)),
            NetworkOutcome.Offline,
        )
        val cache = AppsCache(api)

        cache.refresh("https://hub.example", "tok")

        assertEquals(listOf(memory), cache.refresh("https://hub.example", "tok"))
    }

    @Test
    fun `a failure before anything succeeded yields an empty list, not a crash`() = runTest {
        val cache = AppsCache(FakeAppsApi(NetworkOutcome.Timeout))

        assertEquals(emptyList<AppDto>(), cache.refresh("https://hub.example", "tok"))
    }

    @Test
    fun `lastKnown is empty until a refresh succeeds, then serves without the network`() = runTest {
        val api = FakeAppsApi(NetworkOutcome.Success(listOf(memory)))
        val cache = AppsCache(api)

        assertEquals(emptyList<AppDto>(), cache.lastKnown())
        cache.refresh("https://hub.example", "tok")

        assertEquals(listOf(memory), cache.lastKnown())
        assertEquals(1, api.calls)
    }
}
