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
    fun `connection and token opens straight into the menu`() {
        // Menu is the signed-in home for now — there is no chat thread yet to land
        // in instead.
        assertEquals(Menu, StartupState.SignedIn(connection).toStartDestination())
    }
}
