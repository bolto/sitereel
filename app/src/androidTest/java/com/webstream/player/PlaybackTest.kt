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

    @Test
    fun closeButtonReturnsToThePageOfTheVideo() {
        tap(card("Film 1"))
        assertPlays("Film-1", 1)
        await("the close button") { control("close") }.click()
        awaitGone(view("player"))
        await(view("video_title").text("Film-1 part 1"))
        await(episode(2))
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

    /** With the real Vue, as many sites are made. A film's own page has no player, only a button that leads to it. */
    @Test
    fun filmOfVueSitePlaysFromItsPlayerPage() {
        start(BrowserActivity.intent(context, site.url + "vue/"))
        tap(card("Vue-2"))
        await(card("Other-1"))
        await(view("video_title").text("Vue-2"))
        tap(view("play_video"))
        assertPlays("Vue-2", episode = 1)
        leavePlayer()
        device.pressBack()
        await(card("Other-1"))
        device.pressBack()
        await(watchedCard("Vue-2"))
    }

    @Test
    fun cardOpenedByScriptPlays() {
        chooseCategory("Clips")
        tap(card("Clip 2"))
        assertPlays("Clip-2", 1)
    }

    @Test
    fun triesTheNextStreamWhenOneFails() {
        chooseCategory("Bad")
        tap(card("Backup 1"))
        assertPlays("Backup-1", 1)
        assertTrue(site.requests.any { it.isFromApp && it.path == "/missing/1.mp4" })
    }

    @Test
    fun explainsWhenNothingPlaysAndRetries() {
        chooseCategory("Bad")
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
    fun playsHls() = assertPlaysInParts("HLS", listOf("master.m3u8", "video.m3u8") + (0..5).map { "part$it.ts" })

    @Test
    fun playsDash() = assertPlaysInParts("DASH", listOf("manifest.mpd", "init.m4s") + (1..6).map { "part$it.m4s" })

    /** The site refuses each playlist and segment without the page's headers and cookie. */
    private fun assertPlaysInParts(name: String, files: List<String>) {
        chooseCategory("Formats")
        tap(card("$name 1"))
        assertAdvances()
        val expected = files.map { "/stream/$name-1/$it" }.toSet()
        fun requests() = site.requests.filter { it.path.startsWith("/stream/") }
        await("all parts of the stream") { true.takeIf { requests().map { it.path }.toSet() == expected } }
        assertTrue("Loaded by the browser engine", requests().all { it.isFromApp })
        assertEquals(setOf(200), requests().map { it.status }.toSet())
    }

    @Test
    fun cardOpenedInNewWindowPlays() {
        chooseCategory("Clips")
        tap(card("Clip 3"))
        assertPlays("Clip-3", 1)
    }
}
