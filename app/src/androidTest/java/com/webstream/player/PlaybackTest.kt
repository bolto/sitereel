package com.webstream.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun triesTheNextStreamWhenOneFails() {
        tap(category("Broken"))
        tap(card("Backup 1"))
        assertPlays("Backup-1", 1)
        assertTrue(site.requests.any { it.isFromApp && it.path == "/missing/1.mp4" })
    }

    @Test
    fun explainsWhenNothingPlaysAndRetries() {
        tap(category("Broken"))
        tap(card("Gone 1"))
        await(view("failure_text"))
        await(view("title").text("Gone-1 part 1"))
        val before = site.requests.count { it.isFromApp && it.path == "/missing/2.mp4" }
        tap(view("failure_retry"))
        await("the stream to be asked for again") {
            true.takeIf { site.requests.count { it.isFromApp && it.path == "/missing/2.mp4" } > before }
        }
        await(view("failure_text"))
        tap(view("failure_back"))
        awaitGone(view("player"))
    }

    @Test
    fun cardOpenedInNewWindowPlays() {
        tap(category("Clips"))
        tap(card("Clip 3"))
        assertPlays("Clip-3", 1)
    }
}
