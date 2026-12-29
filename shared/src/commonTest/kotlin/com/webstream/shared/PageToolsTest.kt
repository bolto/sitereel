package com.webstream.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PageToolsTest {

    private val tools = PageTools("TOOLS\n")

    @Test
    fun readsMenusFromBothPlatforms() {
        val json = """[{"index":0,"title":"电影","url":null,"children":[
            {"index":1,"title":"动作片","url":"https://x.com/1","children":[]}]}]"""
        val expected = listOf(MenuEntry(0, "电影", null, listOf(MenuEntry(1, "动作片", "https://x.com/1"))))
        assertEquals(expected, tools.parseMenu(json))
        val wrapped = "\"" + json.replace("\"", "\\\"").replace("\n", "\\n") + "\""
        assertEquals(expected, tools.parseMenu(wrapped))
        listOf(null, "null", "", "{}", "\"oops\"").forEach { assertEquals(emptyList(), tools.parseMenu(it), it) }
    }

    @Test
    fun readsPages() {
        val json = """{"url":"https://x.com/","title":"X","videos":[{"title":"A","url":"https://x.com/a",
            "image":"https://x.com/a.jpg"}],"episodes":[],"next":null,"hasPlayer":true,"media":[]}"""
        val expected = PageContent(
            "https://x.com/", "X", listOf(PageLink("A", "https://x.com/a", "https://x.com/a.jpg")), hasPlayer = true,
        )
        assertEquals(expected, tools.parsePage(json))
        listOf(null, "null", "", "[]", "\"oops\"").forEach { assertNull(tools.parsePage(it), it) }
    }

    @Test
    fun quotesTextSafely() {
        assertEquals("""TOOLS.search("a\"); alert(\"\\", null)""", tools.searchScript("a\"); alert(\"\\", null))
        assertEquals("TOOLS.menu(null)", tools.menuScript(null))
    }

    @Test
    fun usesTheSitesSearchAddress() {
        val site = Site(
            id = "x", name = mapOf("en" to "X"), url = "https://x.com", hosts = listOf("x.com"),
            searchUrl = "https://x.com/s?q={query}",
        )
        assertEquals("https://x.com/s?q=%E7%94%B5%E5%BD%B1%20a%26b", site.searchUrlFor("电影 a&b"))
        assertNull(site.copy(searchUrl = null).searchUrlFor("a"))
    }
}
