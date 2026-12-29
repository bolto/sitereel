package com.webstream.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class PageHistoryTest {

    @Test
    fun keepsEachPageOnceNewestFirstWithItsTitle() {
        val history = PageHistory().with(VisitedPage("a")).with(VisitedPage("a", "A")).with(VisitedPage("b", "B")).with(VisitedPage("a"))
        assertEquals(listOf(VisitedPage("a", "A"), VisitedPage("b", "B")), history.pages)
        assertEquals("a\tA\nb\tB", history.toText())
        assertEquals(history, PageHistory.parse(history.serialize()))
    }

    @Test
    fun dropsTheOldest() {
        val history = (0..PageHistory.MOST).fold(PageHistory()) { all, number -> all.with(VisitedPage("$number")) }
        assertEquals(PageHistory.MOST, history.pages.size)
        assertEquals("1", history.pages.last().url)
    }

    @Test
    fun startsAnewFromUnusableText() = assertEquals(PageHistory(), PageHistory.parse("{"))
}
