package com.webstream.shared

import kotlin.test.Test
import kotlin.test.assertEquals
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

    private fun goes(url: String, isRedirect: Boolean = false, hasGesture: Boolean = false) =
        guard.allows(url, isRedirect, hasGesture)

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
    fun ignoresGesturesWhileCovered() {
        assertFalse(goes("https://ads.test/", hasGesture = true))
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

    @Test
    fun obeysTapsInTheWebPage() {
        guard.covered = false
        assertFalse(goes("https://login.test/"))
        assertTrue(goes("https://login.test/", hasGesture = true))
        assertTrue(goes("https://login2.test/", isRedirect = true))
        guard.page = "https://login2.test/"
        assertTrue(goes("https://example.com/signed-in"), "back to the site that was opened")
    }

    @Test
    fun sendsFormsElsewhereOnlyFromTheWebPage() {
        assertTrue(guard.allowsForm("https://example.com/search"))
        assertFalse(goes("https://ads.test/", isRedirect = true))
        assertFalse(guard.allowsForm("https://login.test/"))
        guard.covered = false
        assertTrue(guard.allowsForm("https://login.test/"))
        assertTrue(goes("https://login2.test/", isRedirect = true))
    }

    @Test
    fun opensWindowsOnlyForTaps() {
        val own = "https://example.com/v/1"
        val other = "https://login.test/"
        assertFalse(guard.mayOpenWindow(hasGesture = true))
        guard.onScriptedTap()
        assertTrue(guard.mayOpenWindow(hasGesture = false))
        assertEquals(listOf(true, false), listOf(own, other).map { guard.allowsWindow(it, it) })

        guard.covered = false
        assertFalse(guard.mayOpenWindow(hasGesture = false))
        assertTrue(guard.mayOpenWindow(hasGesture = true))
        assertTrue(guard.allowsWindow(own, null))
        assertTrue(guard.allowsWindow(other, other))
        assertFalse(guard.allowsWindow("https://ads.test/", other))
        assertFalse(guard.allowsWindow("https://ads.test/", null))
    }
}
