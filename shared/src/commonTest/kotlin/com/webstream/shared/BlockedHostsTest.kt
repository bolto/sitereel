package com.webstream.shared

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BlockedHostsTest {

    private val blocked = BlockedHosts("# Adverts\nads.test\n\n Track.Example.com # with a note\r\ncdn.test\n")

    @Test
    fun matchesHostsAndTheirSubdomains() {
        listOf("https://ads.test/a.js", "http://x.y.ADS.test:8080/", "https://track.example.com/?q", "wss://ads.test/")
            .zip(listOf(true, true, true, false)) { url, expected -> assertTrue(blocked.contains(url) == expected, url) }
        listOf("https://notads.test/", "https://ads.test.com/", "https://example.com/?u=https://ads.test/", "https://test/", "data:,ads.test")
            .forEach { assertFalse(blocked.contains(it), it) }
    }

    @Test
    fun keepsTheSiteAndItsStreams() {
        val site = Site(
            "x", mapOf("en" to "X"), "https://x.test/", listOf("x.test"),
            streamRules = listOf(StreamRule("cdn\\.test/live", StreamType.HLS)),
        )
        val guard = NavigationGuard(SiteRegistry(listOf(site), emptyList())).apply { page = site.url }
        assertTrue(blocked.blocks("https://ads.test/spot.mp4", site, guard))
        assertTrue(blocked.blocks("https://cdn.test/a.js", site, guard))
        assertFalse(blocked.blocks("https://cdn.test/live?id=1", site, guard))
        guard.page = "https://www.ads.test/"
        assertFalse(blocked.blocks("https://ads.test/a.js", null, guard))
    }
}
