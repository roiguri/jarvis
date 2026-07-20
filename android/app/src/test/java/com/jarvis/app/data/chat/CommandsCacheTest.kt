package com.jarvis.app.data.chat

import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The lazy, process-lifetime cache above [CommandsApi] — fetch once, serve from memory,
 * and never let a transient failure calcify into a permanently empty menu.
 */
class CommandsCacheTest {

    private val card = CommandDto("card", "Show a card")
    private val confirm = CommandDto("confirm", "Ask yes or no")

    @Test
    fun `a successful fetch returns the declared list, mapped 1 to 1`() = runTest {
        val api = FakeCommandsApi(NetworkOutcome.Success(listOf(card, confirm)))
        val cache = CommandsCache(api)

        val commands = cache.commands("https://hub.example", "tok")

        assertEquals(listOf(card, confirm), commands)
    }

    @Test
    fun `a second call after a success does not hit the network again`() = runTest {
        val api = FakeCommandsApi(NetworkOutcome.Success(listOf(card)))
        val cache = CommandsCache(api)

        cache.commands("https://hub.example", "tok")
        cache.commands("https://hub.example", "tok")

        assertEquals(1, api.calls)
    }

    @Test
    fun `a failed first fetch yields an empty list and does not poison the cache`() = runTest {
        val api = FakeCommandsApi(NetworkOutcome.Offline)
        val cache = CommandsCache(api)

        val commands = cache.commands("https://hub.example", "tok")

        assertEquals(emptyList<CommandDto>(), commands)

        // The next call must retry the network, not replay the cached failure.
        api.next = NetworkOutcome.Success(listOf(card))
        val retried = cache.commands("https://hub.example", "tok")

        assertEquals(listOf(card), retried)
        assertEquals(2, api.calls)
    }

    @Test
    fun `every transient failure leaves the cache retryable, not just Offline`() = runTest {
        val transients = listOf(
            NetworkOutcome.Offline,
            NetworkOutcome.Timeout,
            NetworkOutcome.Unreachable,
            NetworkOutcome.UnexpectedBody,
            NetworkOutcome.HttpFailure(500, null),
        )
        for (transient in transients) {
            val api = FakeCommandsApi(transient)
            val cache = CommandsCache(api)

            assertEquals(
                "$transient must yield an empty list, not crash",
                emptyList<CommandDto>(),
                cache.commands("https://hub.example", "tok"),
            )

            api.next = NetworkOutcome.Success(listOf(card))
            cache.commands("https://hub.example", "tok")
            assertEquals("$transient must not poison the cache", 2, api.calls)
        }
    }

    @Test
    fun `an empty declared list is cached and served the same as a non-empty one`() = runTest {
        val api = FakeCommandsApi(NetworkOutcome.Success(emptyList()))
        val cache = CommandsCache(api)

        val first = cache.commands("https://hub.example", "tok")
        val second = cache.commands("https://hub.example", "tok")

        assertEquals(emptyList<CommandDto>(), first)
        assertEquals(emptyList<CommandDto>(), second)
        assertEquals("an empty declared list is a valid state, not a miss to retry", 1, api.calls)
    }
}

// -------------------------------------------------------------------------- fakes

private class FakeCommandsApi(var next: NetworkOutcome<List<CommandDto>>) : CommandsApi {
    var calls = 0
        private set

    override suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<CommandDto>> {
        calls++
        return next
    }
}
