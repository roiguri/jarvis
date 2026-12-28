package com.jarvis.app.data.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkRouteTest {

    @Test
    fun parsesLiveRoute() {
        assertEquals(DeepLinkRoute.Live, DeepLinkRoute.parse("jarvis://live"))
        assertEquals(DeepLinkRoute.Live, DeepLinkRoute.parse("JARVIS://LIVE/"))
        assertEquals(DeepLinkRoute.Live, DeepLinkRoute.parse("  jarvis://live?src=shortcut#top  "))
    }

    @Test
    fun parsesVoiceRoute() {
        assertEquals(DeepLinkRoute.Voice, DeepLinkRoute.parse("jarvis://voice"))
        assertEquals(DeepLinkRoute.Voice, DeepLinkRoute.parse("jarvis://VOICE/"))
    }

    @Test
    fun parsesMiniAppRoutes() {
        assertEquals(DeepLinkRoute.MiniApp("memory"), DeepLinkRoute.parse("jarvis://app/memory"))
        assertEquals(DeepLinkRoute.MiniApp("travel"), DeepLinkRoute.parse("jarvis://app/travel"))
        assertEquals(DeepLinkRoute.MiniApp("fitness"), DeepLinkRoute.parse("jarvis://app/fitness"))
        assertEquals(DeepLinkRoute.MiniApp("collections"), DeepLinkRoute.parse("jarvis://app/collections"))
        assertEquals(DeepLinkRoute.MiniApp("memory"), DeepLinkRoute.parse("jarvis://app/MEMORY/"))
    }

    @Test
    fun parsesCollectionRouteAndUrlEncodedSegments() {
        assertEquals(DeepLinkRoute.Collection(0), DeepLinkRoute.parse("jarvis://app/collections/0"))
        assertEquals(DeepLinkRoute.Collection(42), DeepLinkRoute.parse("jarvis://app/collections/42"))
        assertEquals(DeepLinkRoute.Collection(42), DeepLinkRoute.parse("jarvis://app/collections/%34%32"))
        assertEquals(DeepLinkRoute.Collection(42), DeepLinkRoute.parse("jarvis://app/collections/%2042%20"))
        assertEquals(DeepLinkRoute.MiniApp("memory"), DeepLinkRoute.parse("jarvis://app/%6D%65%6D%6F%72%79"))
    }

    @Test
    fun roundTripsAllRoutes() {
        val routes = listOf(
            DeepLinkRoute.Live,
            DeepLinkRoute.Voice,
            DeepLinkRoute.MiniApp("memory"),
            DeepLinkRoute.MiniApp("travel"),
            DeepLinkRoute.MiniApp("fitness"),
            DeepLinkRoute.MiniApp("collections"),
            DeepLinkRoute.Collection(17),
        )
        for (route in routes) {
            assertEquals(route, DeepLinkRoute.parse(route.toUriString()))
        }
    }

    @Test
    fun rejectsInvalidUris() {
        val invalid = listOf(
            null,
            "",
            "   ",
            "jarvisapp://connect?base_url=https://hub.example",
            "https://jarvis.example/live",
            "jarvis://",
            "jarvis://unknown",
            "jarvis://live/extra",
            "jarvis://voice/now",
            "jarvis://app",
            "jarvis://app/",
            "jarvis://app/memory/123",
            "jarvis://app/collections/not-an-int",
            "jarvis://app/collections/-1",
            "jarvis://app/collections/42/extra",
            "jarvis://app/bad%20space",
        )
        for (raw in invalid) {
            assertNull("Expected null for: $raw", DeepLinkRoute.parse(raw))
        }
    }
}
