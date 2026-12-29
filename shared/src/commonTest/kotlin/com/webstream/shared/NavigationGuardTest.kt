package com.webstream.shared

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class NavigationGuardTest {

    private val clock = TestTimeSource()
    private val site = Site("x", mapOf("en" to "X"), "https://www.example.com/", listOf("example.com", "example.tv"))
    private val guard = NavigationGuard(SiteRegistry(listOf(site), emptyList()), clock).apply {
        onOpened(site.url)
        page = site.url
    }

    private fun goes(url: String, isRedirect: Boolean = false) = guard.allows(url, isRedirect)

    @Test
    fun movesWithinTheSite() {
        listOf("https://example.com/a", "http://m.example.com/", "https://example.tv/").forEach {
            assertTrue(goes(it), it)
        }
        listOf("https://ads.test/", "https://notexample.com/", "https://example.com.ads.test/").forEach {
            assertFalse(goes(it), it)
        }
    }

    @Test
    fun staysOnTheSiteAfterATap() {
        guard.onScriptedTap()
        assertFalse(goes("https://ads.test/"))
    }

    @Test
    fun followsRedirectsOnlyOfWhatTheUserAskedFor() {
        assertTrue(goes("https://moved.test/", isRedirect = true))

        assertTrue(goes("https://example.com/out")) // By a script.
        assertFalse(goes("https://ads.test/", isRedirect = true))
        assertTrue(goes("https://example.com/b", isRedirect = true))

        guard.onScriptedTap()
        assertTrue(goes("https://example.com/out"))
        assertTrue(goes("https://moved.test/", isRedirect = true))

        clock += 10.seconds
        assertTrue(goes("https://example.com/out"))
        assertFalse(goes("https://ads.test/", isRedirect = true))
    }

    @Test
    fun refusedLoadLeavesTheUsersOwnRunning() {
        guard.onOpened("https://example.com/v/1")
        assertFalse(goes("https://ads.test/"))
        assertTrue(goes("https://moved.test/", isRedirect = true))
    }
}
