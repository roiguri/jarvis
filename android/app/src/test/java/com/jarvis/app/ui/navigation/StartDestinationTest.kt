package com.jarvis.app.ui.navigation

import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.StartupState
import org.junit.Assert.assertEquals
import org.junit.Test

class StartDestinationTest {

    private val connection = Connection(
        baseUrl = "https://jarvis.example.com",
        userId = "alex",
        displayName = "Alex",
        deviceId = "d_1",
    )

    @Test
    fun `no connection opens onboarding`() {
        assertEquals(Welcome, StartupState.NeedsOnboarding.toStartDestination())
    }

    @Test
    fun `a connection with no token opens sign-in, host already known`() {
        val destination = StartupState.NeedsSignIn(connection).toStartDestination()
        assertEquals(SignIn(baseUrl = "https://jarvis.example.com"), destination)
    }

    @Test
    fun `connection and token opens straight into the chat thread`() {
        assertEquals(Chat, StartupState.SignedIn(connection).toStartDestination())
    }
}
