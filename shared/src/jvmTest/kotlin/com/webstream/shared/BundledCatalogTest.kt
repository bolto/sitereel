package com.webstream.shared

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Checks the lists that ship with the app, so that a bad entry fails the build's tests. */
class BundledCatalogTest {

    private val sites = SiteCatalog.parse(File("assets/sites.json").readText())

    @Test
    fun entriesAreUsable() {
        assertEquals(sites.size, sites.map { it.id }.toSet().size, "ids must be unique")
        sites.forEach { site ->
            assertTrue(site.covers(assertNotNull(WebAddress.hostOf(site.url))), "${site.id}: url outside hosts")
            assertTrue(!UnsupportedSites.matches(site.url), "${site.id}: unsupported service")
            assertTrue(site.name.keys.containsAll(listOf("en", "zh-Hans", "zh-Hant")), "${site.id}: missing name")
        }
    }

    @Test
    fun blockedHostsAreUsable() {
        val text = File("assets/blocked_hosts.txt").readText()
        val lines = text.lines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
        assertEquals(lines.size, lines.toSet().size, "listed twice")
        lines.forEach { assertTrue(Regex("([a-z0-9-]+\\.)+[a-z]+").matches(it), it) }
        sites.forEach { assertTrue(!BlockedHosts(text).contains(it.url), "${it.id} is blocked") }
    }
}
