package com.webstream.player

import android.content.ClipboardManager
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/** A website whose page for phones leaves out most of its menu, and that opens everything by script. */
class WholeMenuTest : AppTest() {

    @Before
    fun open() = openSite("phone")

    @Test
    fun showsTheMenuOfThePageForComputers() {
        chooseCategory("Shows")
        awaitInDropdown("subcategories", "War")
        chooseSubcategory("Drama")
        // The genre of shows, not the one of films with the same name.
        await(card("Shows-Drama 1"))
        chooseCategory("Films")
        awaitInDropdown("subcategories", "Comedy")
        chooseSubcategory("Drama")
        await(card("Films-Drama 1"))
        await(view("categories").text("Films"))
        await(view("subcategories").text("Drama"))
    }

    @Test
    fun remembersTheMenu() {
        awaitInDropdown("categories", "Shows")
        device.pressBack()
        site.requests.clear()
        openSite("phone")
        awaitInDropdown("categories", "Shows")
        assertEquals(1, site.requests.count { it.path == "/phone" })
    }

    /** A phone is sent home from this category's address, but the home page's own menu leads to it. */
    @Test
    fun clicksInThePageWhatPhonesAreSentAwayFrom() {
        awaitInDropdown("categories", "Hot")
        chooseCategory("Hot")
        chooseSubcategory("Ranking")
        await(card("Ranked 1"))
    }

    @Test
    fun showsTheFirstEntryOfHeadingThatLeadsNowhere() {
        awaitInDropdown("categories", "Hot")
        chooseCategory("Hot")
        await(card("Ranked 1"))
        awaitGone(card("Film 1"))
    }

    /** This category's address only works within the site, whose page for phones has a shorter name for it. */
    @Test
    fun usesTheClosestEntryOfThePageWhereTheAddressGivesNothing() {
        awaitInDropdown("categories", "Hot")
        chooseCategory("Hot")
        chooseSubcategory("Best Films")
        await(card("Films 1"))
    }

    @Test
    fun listsAndPlaysEpisodesThatAreNotLinks() {
        chooseCategory("Series")
        tap(card("Series 1"))
        await(episode(1))
        await(episode(TestSite.EPISODES))
        tap(episode(2))
        assertPlays("Series-1", episode = 2)
        // Back on the page of the series, which has no player.
        leavePlayer()
        await(view("play_video"))
        device.pressBack()
        await(By.textStartsWith("Series-1").hasAncestor(view("videos")))
        await(episode(3))
    }

    @Test
    fun copiesAddresses() {
        chooseCategory("Shows")
        chooseSubcategory("Drama")
        await(card("Shows-Drama 1"))
        tap(view("address_area"))
        assertEquals("${site.url}category/Shows-Drama", clipboard())
        tap(view("more"))
        tap(view("title").text(text(R.string.page_addresses)))
        tap(confirmButton)
        val copied = clipboard().lines()
        assertEquals("${site.url}category/Shows-Drama\tShows › Drama", copied.first())
        assertFalse(copied.none { it.startsWith("${site.url}phone") })
    }

    /** Read while the app is in front, as others may not. */
    private fun clipboard(): String {
        var text = ""
        await("a copied address") {
            instrumentation.runOnMainSync {
                text = context.getSystemService(ClipboardManager::class.java).primaryClip
                    ?.getItemAt(0)?.text?.toString().orEmpty()
            }
            true.takeIf { text.startsWith(site.url) && text != seen }
        }
        seen = text
        return text
    }

    private var seen = ""
}
