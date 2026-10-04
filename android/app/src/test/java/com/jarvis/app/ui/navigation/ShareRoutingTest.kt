package com.jarvis.app.ui.navigation

import android.content.Context
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [routesWaitingShareToChat] against back-stack entries built from the app's own route classes, so
 * the test answers for the same `hasRoute` matching the running app does, not for a stand-in.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShareRoutingTest {

    private fun entryFor(route: Any): NavBackStackEntry {
        val nav = NavHostController(ApplicationProvider.getApplicationContext<Context>())
        nav.navigatorProvider.addNavigator(ComposeNavigator())
        nav.graph = nav.createGraph(startDestination = Welcome) {
            composable<Welcome> {}
            composable<SignIn> {}
            composable<Chat> {}
            composable<Search> {}
            composable<AppScreen> {}
            composable<Settings> {}
        }
        if (route != Welcome) nav.navigate(route)
        return nav.currentBackStackEntry!!
    }

    @Test
    fun `a share waiting on search is routed to the chat`() {
        assertTrue(entryFor(Search).routesWaitingShareToChat())
    }

    @Test
    fun `a share waiting on an app screen is routed to the chat`() {
        assertTrue(entryFor(AppScreen(ns = "memory")).routesWaitingShareToChat())
    }

    @Test
    fun `a share waiting on settings is routed to the chat`() {
        assertTrue(entryFor(Settings).routesWaitingShareToChat())
    }

    /** The chat claims a share itself the moment it is composed; routing to it would be a no-op. */
    @Test
    fun `the chat itself does not route`() {
        assertFalse(entryFor(Chat).routesWaitingShareToChat())
    }

    /** Onboarding has no session for a share to land in, so it holds the share until sign-in. */
    @Test
    fun `onboarding destinations do not route`() {
        assertFalse(entryFor(Welcome).routesWaitingShareToChat())
        assertFalse(entryFor(SignIn(baseUrl = "https://hub.example")).routesWaitingShareToChat())
    }
}
