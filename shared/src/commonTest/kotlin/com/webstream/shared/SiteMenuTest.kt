package com.webstream.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SiteMenuTest {

    private val menu = SiteMenu(
        listOf(
            MenuEntry(0, "Home", "https://a.example/"),
            MenuEntry(1, "Films", null, listOf(MenuEntry(2, "Drama", null), MenuEntry(3, "War", null))),
            MenuEntry(4, "TV", null, listOf(MenuEntry(5, "Drama", null))),
        ),
        readAt = 7,
    )

    @Test
    fun keepsAddressOfTheRightOneOfTwoAlikeEntries() {
        val known = menu.withAddress(listOf("TV", "Drama"), "https://a.example/tv/drama")
        assertEquals("https://a.example/tv/drama", known.find(listOf("TV", "Drama"))?.url)
        assertNull(known.find(listOf("Films", "Drama"))?.url)
        assertEquals(known, menu.withAddressesOf(known))
        assertEquals(listOf("TV", "Drama"), known.pathOf("https://a.example/tv/drama#top"))
    }

    @Test
    fun isUnchangedByUnknownPath() {
        assertEquals(menu, menu.withAddress(listOf("Films", "Western"), "https://a.example/x"))
        assertEquals(menu, menu.withAddress(listOf("Radio"), "https://a.example/x"))
        assertNull(menu.find(listOf("Radio", "Drama")))
        assertNull(menu.pathOf("https://a.example/other"))
    }

    @Test
    fun dropsAddressesThatSeveralEntriesShare() {
        val wrong = menu.withAddress(listOf("Films"), "https://a.example").withAddress(listOf("TV"), "https://a.example/tv")
        val cleaned = wrong.withoutSharedAddresses()
        assertEquals("https://a.example/", cleaned.find(listOf("Home"))?.url)
        assertNull(cleaned.find(listOf("Films"))?.url)
        assertEquals("https://a.example/tv", cleaned.find(listOf("TV"))?.url)
    }

    @Test
    fun knowsTheSamePageWithAndWithoutSlash() {
        assertTrue(SiteMenu.isSamePage("https://a.example", "https://a.example/#top"))
        assertEquals(false, SiteMenu.isSamePage("https://a.example", "https://a.example/tv"))
    }

    @Test
    fun survivesStorage() {
        assertEquals(menu, SiteMenu.parse(menu.serialize()))
        assertNull(SiteMenu.parse("{"))
        assertTrue(menu.hasSubmenus)
    }
}
