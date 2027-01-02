package com.webstream.player

import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Browsing a website through the native screen. */
class BrowsingTest : AppTest() {

    @Before
    fun open() = openSite()

    @Test
    fun showsVideosAsCardsWithPictures() {
        await(card("Film 2"))
        await("the app to load a card's picture as the page would") {
            site.requests.firstOrNull { it.isFromApp && it.path == "/picture/1.png" && it.headers["referer"] == site.url }
        }
    }

    @Test
    fun reachesAllEntriesOfLongMenu() {
        start(BrowserActivity.intent(context, site.url + "wide"))
        await(card("Wide-0 1"))
        for (number in listOf(50, 3)) {
            chooseCategory("Entry $number")
            await(card("Wide-$number 1"))
            await(view("categories").text("Entry $number"))
        }
    }

    @Test
    fun opensCategoryFromSubmenu() {
        chooseCategory("Films")
        // The heading is a page itself, with its entries in a second dropdown.
        await(card("Films 1"))
        awaitInDropdown("subcategories", "Comedy")
        chooseSubcategory("Drama")
        await(card("Drama 1"))
        awaitGone(card("Film 1"))
    }

    @Test
    fun categoriesStillWorkAfterPageWithoutVideosOrMenu() {
        chooseCategory("Join")
        val start = SystemClock.uptimeMillis()
        await(view("empty_text"))
        assertTrue("Said so only after a long wait", SystemClock.uptimeMillis() - start < 10_000)
        chooseCategory("TV")
        await(card("TV 1"))
        awaitGone(card("Film 1"))
    }

    /** Some sites show another video without changing their address. */
    @Test
    fun opensVideoThatThePageShowsInPlace() {
        start(BrowserActivity.intent(context, site.url + "in-place"))
        tap(card("Place-2"))
        await(view("video_title").text("Place-2"))
        await(card("Place-2-1"))
        awaitGone(card("Place-1"))
        tap(card("Place-2-3"))
        await(view("video_title").text("Place-2-3"))
        await(card("Place-2-3-1"))
        awaitGone(card("Place-2-1"))
    }

    @Test
    fun replacesTheListThatComesAfterTheAddress() = assertReplacesTheList("router")

    @Test
    fun replacesTheListWhenOnlyTheEndOfTheAddressChanges() = assertReplacesTheList("query")

    @Test
    fun refreshAsksAgainForPageThatDoesNotCome() {
        chooseCategory("Stuck")
        await("the page to be asked for") { site.requests.firstOrNull { it.path == "/stuck-asked" } }
        tap(view("refresh"))
        await(card("Unstuck 1"))
    }

    private fun assertReplacesTheList(page: String) {
        start(BrowserActivity.intent(context, site.url + page))
        await(card("Old 1"))
        chooseCategory("New")
        await(card("New 1"))
        awaitGone(card("Old 1"))
        chooseCategory("Other")
        await(card("Other 1"))
        awaitGone(card("New 1"))
    }

    @Test
    fun opensThePagesOfListThatHaveNoAddress() {
        start(BrowserActivity.intent(context, site.url + "pages"))
        await(card("Part-1-1"))
        choosePage(By.text("2"))
        await(card("Part-2-1"))
        awaitGone(card("Part-1-1"))
        choosePage(By.desc(text(R.string.next_page)))
        await(card("Part-3-1"))
        // The last page has no next one.
        scrollTo(By.text("3").hasAncestor(view("pages")), Direction.DOWN)
        assertFalse(device.hasObject(By.desc(text(R.string.next_page))))
        choosePage(By.desc(text(R.string.previous_page)))
        tap(card("Part-2-2"))
        await(view("video_title").text("Part-2-2 · Episode 1"))
    }

    private fun choosePage(button: BySelector) {
        val page = button.hasAncestor(view("pages"))
        scrollTo(page, Direction.DOWN)
        tap(page)
    }

    @Test
    fun refreshLoadsThePageAgain() {
        chooseCategory("Films")
        await(card("Films 1"))
        site.requests.clear()
        tap(view("refresh"))
        await("the page to be asked for again") { site.requests.firstOrNull { it.path == "/category/Films" } }
        await(card("Films 1"))
    }

    /** Websites may let browsers keep a list for a while, but refreshing is to ask for it anew. */
    @Test
    fun refreshFetchesTheListThatThePageKeeps() {
        start(BrowserActivity.intent(context, site.url + "fetched"))
        await(card("Fetch-1 1"))
        for (time in 2..3) {
            tap(view("refresh"))
            await(card("Fetch-$time 1"))
            awaitGone(card("Fetch-${time - 1} 1"))
        }
    }

    /** The website itself is at the last page that was added by then. */
    @Test
    fun refreshStartsLongListFromItsFirstPage() {
        scrollTo(card("Film ${TestSite.PAGE_SIZE + 1}"), Direction.DOWN)
        site.requests.clear()
        tap(view("refresh"))
        await("the first page to be asked for again") { site.requests.firstOrNull { it.path == "/" } }
        await(card("Film 1"))
        scrollTo(card("Film ${TestSite.PAGE_SIZE + 1}"), Direction.DOWN)
    }

    @Test
    fun refreshingTwiceStaysOnThePage() {
        start(BrowserActivity.intent(context, site.url + "router"))
        await(card("Old 1"))
        chooseCategory("New")
        await(card("New 1"))
        site.requests.clear()
        tap(view("refresh"))
        tap(view("refresh"))
        await(card("Old 1")) // What this address gives when loaded.
        assertTrue(site.requests.any { it.path == "/router/New" })
        assertFalse(site.requests.any { it.path == "/router" })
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

    /** The browser engine is only for parsing, so nothing of it may be on the screen. */
    @Test
    fun showsNothingOfTheWebPage() {
        await(card("Film 1"))
        assertFalse(device.hasObject(By.clazz("android.webkit.WebView")))
        assertFalse(device.hasObject(By.text(TestSite.WEB_ONLY_TEXT)))
    }

    @Test
    fun keepsAdvertsAndDialogsOut() {
        chooseCategory("Noisy")
        // The page only adds its cards once its dialogs have been answered.
        await(card("Quiet 1"))
        assertFalse(device.hasObject(By.textContains(TestSite.DIALOG_TEXT)))
        // The advert host is answered by the app itself: it has no such script.
        await(card("Advert answered 1"))
        assertFalse(site.requests.any { it.path == "/advert" })
    }
}
