package com.webstream.player

import androidx.test.uiautomator.By
import org.junit.Assert.assertFalse
import org.junit.Test

/** Marks what has played, in lists and among episodes. */
class WatchedTest : AppTest() {

    private fun watchedEpisode(number: Int) =
        By.desc(text(R.string.watched_episode, "Episode $number")).hasAncestor(view("episodes"))

    @Test
    fun remembersVideoThatPlayed() {
        openSite()
        assertFalse(device.hasObject(watchedCard("Film 1")))
        tap(card("Film 1"))
        assertPlays("Film-1", 1)
        leavePlayer()
        device.pressBack()
        await(watchedCard("Film 1"))
        await(card("Film 2"))
        assertFalse(device.hasObject(watchedCard("Film 2")))
        // It is remembered after leaving the website.
        device.pressBack()
        openSite()
        await(watchedCard("Film 1"))
    }

    @Test
    fun asksBeforeClearing() {
        openSite()
        tap(card("Film 1"))
        assertPlays("Film-1", 1)
        leavePlayer()
        device.pressBack()
        await(watchedCard("Film 1"))
        tap(view("more"))
        tap(view("title").text(text(R.string.clear_watched)))
        await(confirmButton)
        // Not confirmed here, as that would also clear the marks of whoever owns the device.
        tap(By.res("android", "button2"))
        await(watchedCard("Film 1"))
    }

    @Test
    fun doesNotMarkVideoThatFailed() {
        openSite()
        chooseCategory("Bad")
        tap(card("Gone 1"))
        await(view("failure_text"))
        tap(view("failure_back"))
        await(view("play_video"))
        device.pressBack()
        await(card("Gone 1"))
        assertFalse(device.hasObject(watchedCard("Gone 1")))
    }

    /** Neither the episodes nor the pages they open tell of each other, only that they are of one series. */
    @Test
    fun marksEpisodesOfTheRightSeries() {
        openSite("phone")
        chooseCategory("Series")
        tap(card("Series 1"))
        tap(episode(2))
        assertPlays("Series-1", 2)
        leavePlayer()
        device.pressBack()
        await(watchedEpisode(2))
        assertFalse(device.hasObject(watchedEpisode(1)))
        device.pressBack()
        await(watchedCard("Series 1"))
        tap(card("Series 2"))
        await(episode(2))
        assertFalse(device.hasObject(watchedEpisode(2)))
    }
}
