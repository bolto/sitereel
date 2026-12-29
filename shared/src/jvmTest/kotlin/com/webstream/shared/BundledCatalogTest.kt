package com.webstream.shared

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Checks the site list that ships with the app, so that a bad entry fails the build's tests. */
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
}
