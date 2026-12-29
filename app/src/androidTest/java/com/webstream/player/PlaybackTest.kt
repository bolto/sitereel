package com.webstream.player

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

/** From a card to the app's own player. */
class PlaybackTest : AppTest() {

    @Before
    fun open() = openSite()

    @Test
    fun cardPlaysProtectedStream() {
        // Without the page's headers the site refuses, so playing proves that the app sends them.
        val media = URL(site.url.trimEnd('/') + site.mediaPath("Film-1", 1))
        assertEquals(403, (media.openConnection() as HttpURLConnection).responseCode)
        site.requests.clear()

        tap(card("Film 1"))
        assertPlays("Film-1", 1)
    }

    /** Repeated, as an episode could once be mistaken for the one before. */
    @Test
    fun switchesEpisodes() {
        tap(card("Film 2"))
        assertPlays("Film-2", 1)
        repeat(3) {
            for (number in listOf(2, 3, 1)) {
                leavePlayer()
                tap(episode(number))
                assertPlays("Film-2", number)
            }
        }
    }

    @Test
    fun cardOpenedByScriptPlays() {
        tap(category("Clips"))
        tap(card("Clip 2"))
        assertPlays("Clip-2", 1)
    }
}
