package com.jarvis.app.data.actions

import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import com.jarvis.app.ui.chat.blocks.BlockTapState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BlockActionCoordinatorTest {

    private class FakeSessionRepo(private val active: ActiveSession?) : SessionRepository {
        override suspend fun resolveStartup(): StartupState =
            if (active != null) StartupState.SignedIn(active.connection) else StartupState.NeedsOnboarding
        override suspend fun currentSession(): ActiveSession? = active
        override suspend fun signIn(baseUrl: String, username: String, password: String, deviceName: String) =
            throw UnsupportedOperationException()
        override suspend fun signOut() = Unit
    }

    private fun activeSession() = ActiveSession(
        connection = Connection(
            baseUrl = "https://hub.test",
            deviceId = "dev_1",
            userId = "user_1",
            displayName = "Roi",
        ),
        token = "tok_test",
    )

    @Test
    fun offlineRefusalSettlesToOfflineRefused() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val api = object : ActionsApi {
            override suspend fun post(
                baseUrl: String,
                token: String,
                messageId: Int,
                actionId: String,
                values: JsonObject?,
            ): NetworkOutcome<Unit> = NetworkOutcome.Offline
        }
        val coord = BlockActionCoordinator(api, FakeSessionRepo(activeSession()), scope)
        coord.tap(42, "confirm")
        scope.advanceUntilIdle()
        assertEquals(BlockTapState.OfflineRefused, coord.tapStates.value[42])
    }

    @Test
    fun alreadyResolvedSettlesToResolvedElsewhere() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val api = object : ActionsApi {
            override suspend fun post(
                baseUrl: String,
                token: String,
                messageId: Int,
                actionId: String,
                values: JsonObject?,
            ): NetworkOutcome<Unit> = NetworkOutcome.HttpFailure(
                status = 409,
                error = ApiError(
                    code = "already_resolved",
                    message = "Already resolved",
                    detail = JsonObject(mapOf("state" to JsonPrimitive("confirmed"))),
                ),
            )
        }
        val coord = BlockActionCoordinator(api, FakeSessionRepo(activeSession()), scope)
        coord.tap(99, "confirm")
        scope.advanceUntilIdle()
        assertEquals(BlockTapState.ResolvedElsewhere("confirmed"), coord.tapStates.value[99])
    }

    @Test
    fun noSessionSettlesToFailed() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val api = object : ActionsApi {
            override suspend fun post(
                baseUrl: String,
                token: String,
                messageId: Int,
                actionId: String,
                values: JsonObject?,
            ): NetworkOutcome<Unit> = NetworkOutcome.Success(Unit)
        }
        val coord = BlockActionCoordinator(api, FakeSessionRepo(null), scope)
        coord.tap(7, "submit")
        scope.advanceUntilIdle()
        assertTrue(coord.tapStates.value[7] is BlockTapState.Failed)
    }
}
