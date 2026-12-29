package com.webstream.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SiteRegistryTest {

    private val empty = SiteRegistry(emptyList(), emptyList())

    @Test
    fun addsFindsAndRemovesSites() {
        val registry = assertNotNull(empty.add("www.example.com/movies", " 电影 ").registry)
        val site = assertNotNull(registry.findByUrl("https://m.example.com/watch/1"))
        assertEquals("电影", site.nameFor("en"))
        assertEquals("https://www.example.com/movies", site.url)
        assertNull(registry.findByUrl("https://notexample.com/"))
        assertTrue(registry.remove(site).all.isEmpty())
    }

    @Test
    fun matchesChineseDomainsAsTheBrowserReportsThem() {
        val registry = assertNotNull(empty.add("例子.中国", "").registry)
        val site = assertNotNull(registry.findByUrl("https://xn--fsqu00a.xn--fiqs8s/a"))
        assertEquals("例子.中国", site.nameFor("en"))
    }

    @Test
    fun explainsWhyASiteCannotBeAdded() {
        assertEquals(AddSiteError.INVALID_ADDRESS, empty.add("not a site", "").error)
        assertEquals(AddSiteError.NOT_SUPPORTED, empty.add("www.netflix.com", "").error)
        val registry = assertNotNull(empty.add("example.com", "").registry)
        assertEquals(AddSiteError.ALREADY_ADDED, registry.add("http://www.example.com/x", "").error)
    }

    @Test
    fun matchesMajorServicesAndTheirSubdomainsOnly() {
        assertTrue(UnsupportedSites.matches("https://m.youtube.com/watch?v=a|b"))
        assertFalse(UnsupportedSites.matches("https://notnetflix.com/"))
        assertFalse(UnsupportedSites.matches("https://example.com/?next=https://netflix.com"))
    }

    @Test
    fun savedSitesSurviveARoundTrip() {
        val sites = assertNotNull(empty.add("example.com", "範例").registry).added
        assertEquals(sites, SiteCatalog.parse(SiteCatalog.serialize(sites)))
    }

    @Test
    fun rejectsBadCatalogs() {
        assertFailsWith<IllegalArgumentException> { SiteCatalog.parse("{") }
        assertFailsWith<IllegalArgumentException> { SiteCatalog.parse("""{"schemaVersion":2,"sites":[]}""") }
        val badPattern = """{"schemaVersion":1,"sites":[{"id":"x","name":{"en":"X"},"url":"https://x.com",
            "hosts":["x.com"],"ignore":["("]}]}"""
        assertFailsWith<IllegalArgumentException> { SiteCatalog.parse(badPattern) }
    }

    @Test
    fun picksTheRightChinese() {
        val name = mapOf("en" to "Film", "zh-Hans" to "电影", "zh-Hant" to "電影")
        listOf("zh-CN", "zh", "zh-Hans-SG", "zh_CN").forEach { assertEquals("电影", LocalizedText.pick(name, it), it) }
        listOf("zh-TW", "zh-HK", "zh-Hant-MO").forEach { assertEquals("電影", LocalizedText.pick(name, it), it) }
        listOf("en-GB", "fr").forEach { assertEquals("Film", LocalizedText.pick(name, it), it) }
        assertEquals("电影", LocalizedText.pick(name - "zh-Hant", "zh-TW"))
    }
}
