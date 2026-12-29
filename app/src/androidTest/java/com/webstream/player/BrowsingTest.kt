package com.webstream.player

import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/** Browsing a website through the native screen. */
class BrowsingTest : AppTest() {

    private val webOnlyText = By.text(TestSite.WEB_ONLY_TEXT)

    @Before
    fun open() = openSite()

    @After
    fun seeAllViews() = device.setCompressedLayoutHierarchy(false)

    @Test
    fun showsVideosAsCardsWithPictures() {
        await(card("Film 2"))
        await("the app to load a card's picture as the page would") {
            site.requests.firstOrNull { it.isFromApp && it.path == "/picture/1.png" && it.headers["referer"] == site.url }
        }
    }

    @Test
    fun opensCategoryFromSubmenu() {
        tap(category("Films"))
        await(dialogItem(text(R.string.all_of, "Films")))
        await(dialogItem("Comedy"))
        tap(dialogItem("Drama"))
        await(card("Drama 1"))
        awaitGone(card("Film 1"))
    }

    @Test
    fun searches() {
        tap(view("search"))
        type(view("query"), "blue & 蓝")
        tap(confirmButton)
        await(card("Found blue & 蓝 1"))
        awaitGone(card("Film 1"))
    }

    @Test
    fun addsNextPageOnScrolling() {
        assertEquals(0, site.requests.count { it.path == "/page/2" })
        scrollTo(card("Film ${TestSite.PAGE_SIZE + 1}"), Direction.DOWN)
        assertEquals(1, site.requests.count { it.path == "/page/2" })
        // Added to the first page rather than shown in its place.
        scrollTo(card("Film 1"), Direction.UP)
    }

    @Test
    fun showsWebPageAndGoesBackToVideos() {
        assertFalse(device.hasObject(view("address")))
        chooseOption(R.string.show_web_page)
        await(view("address").text(site.url))
        await(webOnlyText)
        awaitGone(view("videos"))

        chooseOption(R.string.show_videos)
        await(card("Film 1"))
        awaitGone(view("address"))
    }

    @Test
    fun coveredPageIsHiddenFromAccessibility() {
        // As screen readers see it: without the views that are marked as unimportant.
        device.setCompressedLayoutHierarchy(true)
        await(card("Film 1"))
        assertFalse(device.hasObject(webOnlyText))

        // The text can be found when the page is shown, so its absence means something.
        chooseOption(R.string.show_web_page)
        await(webOnlyText)
        chooseOption(R.string.show_videos)
        await(card("Film 1"))
        awaitGone(webOnlyText)
    }

    private fun chooseOption(title: Int) {
        tap(view("more"))
        tap(menuOption(text(title)))
    }
}
