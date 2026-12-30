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
    fun findsTheNextEpisode() {
        fun links(source: String, vararg numbers: Int) = numbers.map { PageLink("第${it}集", "https://x.com/$source/$it") }
        fun check(episodes: List<PageLink>, vararg expected: Pair<PageLink, PageLink?>) = expected.forEach { (current, next) ->
            assertEquals(next, PageContent("https://x.com/", "X", episodes = episodes).episodeAfter(current), current.url)
        }
        val a = links("a", 1, 2, 10)
        val b = links("b", 1, 2, 10)
        check(a + b, a[0] to a[1], a[1] to a[2], a[2] to null, b[0] to b[1], b[2] to null)
        // The latest first.
        check(a.reversed() + b.reversed(), a[0] to a[1], a[2] to null, b[0] to b[1], b[2] to null)
        // The open one is not a link, or has no number.
        check(listOf(a[0], a[2]), a[1] to a[2], PageLink("X", "https://x.com/") to null)
        check(emptyList(), a[0] to null)
    }

    @Test
    fun namesEpisodes() {
        val episode = PageLink("第2集", "https://x.com/2")
        mapOf(
            "长安" to "长安 · 第2集",
            "长安 第1集" to "长安 · 第2集",
            "长安 - 第 1 集 - 在线观看" to "长安 - - 在线观看 · 第2集",
            "Area 51 - Episode 1" to "Area 51 · 第2集",
            "Episode 1" to "第2集",
            "" to "第2集",
        ).forEach { (series, expected) -> assertEquals(expected, episodeTitle(series, episode)) }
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
