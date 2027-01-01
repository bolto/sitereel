package com.webstream.player

import android.os.SystemClock
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        await(view("video_title").text("Film 1 · Episode 1"))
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

    @Test
    fun nextButtonGoesThroughTheEpisodes() {
        tap(card("Film 2"))
        assertPlays("Film-2", 1)
        for (number in 2..3) {
            site.requests.clear()
            await("the next button") { control("exo_next") }.click()
            await(view("title").text("Film 2 · Episode $number"))
            assertPlays("Film-2", number)
        }
        // There is none after the last.
        control("exo_play_pause")
        assertFalse(device.hasObject(view("exo_next")))
        // Closing the player leads to the page of the episode that it showed last.
        leavePlayer()
        await(view("video_title").text("Film 2 · Episode 3"))
        for (number in 1..3) await(By.desc(text(R.string.watched_episode, "Episode $number")))
    }

    @Test
    fun goesOnByItselfAtTheEnd() {
        tap(card("Film 1"))
        assertPlays("Film-1", 1)
        site.requests.clear()
        await("the end of the time bar") { control("exo_progress") }.visibleBounds.let { device.click(it.right - 2, it.centerY()) }
        await(view("title").text("Film 1 · Episode 2"))
        assertAdvances()
        assertTrue(site.requests.any { it.isFromApp && it.path == site.mediaPath("Film-1", 2) })
        // Android may restart the screen, which must stay with this episode.
        recreateActivity()
        await(view("title").text("Film 1 · Episode 2"))
        assertAdvances()
    }

    /** The page still has the video before when the next episode is asked for. */
    @Test
    fun nextButtonWorksWhereEpisodesPlayInPlace() {
        start(BrowserActivity.intent(context, site.url + "one-page"))
        tap(episode(1))
        assertPlays("one-page", 1)
        for (number in 2..3) {
            site.requests.clear()
            await("the next button") { control("exo_next") }.click()
            await("the stream of episode $number") {
                true.takeIf { site.requests.any { it.isFromApp && it.path == site.mediaPath("one-page", number) } }
            }
            // The page goes on calling itself by the first episode.
            await(view("title").text("One page · Episode $number"))
            assertPlays("one-page", number)
        }
        leavePlayer()
        await(view("video_title").text("One page · Episode 3"))
        await("only the last episode to be selected") { true.takeIf { (1..3).filter { device.findObject(episode(it)).isSelected } == listOf(3) } }
    }

    @Test
    fun nextButtonNeverPlaysTheSameStreamAgainInPlace() = assertNextIsAnother("retry-in-place", "retry-in-place")

    @Test
    fun nextButtonNeverPlaysTheSameStreamAgainOnAnotherPage() = assertNextIsAnother("retry/1", "retry")

    private fun assertNextIsAnother(path: String, video: String) {
        start(BrowserActivity.intent(context, site.url + path))
        tap(episode(1))
        assertAdvances()
        for (number in 2..3) {
            site.requests.clear()
            await("the next button") { control("exo_next") }.click()
            fun played() = site.requests.filter { it.isFromApp && it.path.startsWith("/media/") }.map { it.path.substringBefore('?') }
            await("a stream after the next button") { played().firstOrNull() }
            assertAdvances()
            assertEquals(setOf(site.mediaPath(video, number)), played().toSet())
        }
    }

    /** The page shows only the latest three of six, so the app has to open the others out of sight. */
    @Test
    fun listsAndPlaysEpisodesThatThePageShowsOnlyInParts() {
        start(BrowserActivity.intent(context, site.url + "in-parts"))
        for (number in 1..6) await(episode(number))
        tap(episode(2))
        assertPlays("in-parts", 2)
        for (number in 3..4) { // From one part to the other.
            site.requests.clear()
            await("the next button") { control("exo_next") }.click()
            await(view("title").text("In parts · Episode $number"))
            assertPlays("in-parts", number)
        }
    }

    @Test
    fun staysClosedIfLeftBeforeTheNextEpisodeIsFound() {
        chooseCategory("Bad")
        tap(card("Slow 1"))
        assertPlays("Slow-1", 1)
        await("the next button") { control("exo_next") }.click()
        await(view("waiting"))
        await(view("title").text("Slow 1 · Episode 2"))
        tap(view("close"))
        await(view("video_title").text("Slow 1 · Episode 2"))
        // Its stream comes after 5 seconds, when the player must not open by itself any more.
        val end = SystemClock.uptimeMillis() + 7_000
        while (SystemClock.uptimeMillis() < end) {
            assertFalse(device.hasObject(view("player")))
            SystemClock.sleep(200)
        }
        tap(view("play_video"))
        site.requests.clear()
        assertPlays("Slow-1", 2)
    }

    /** With the real Vue, as many sites are made. A film's own page has no player, only a button that leads to it. */
    @Test
    fun filmOfVueSitePlaysFromItsPlayerPage() {
        start(BrowserActivity.intent(context, site.url + "vue/"))
        tap(card("Vue-2"))
        assertPlays("Vue-2", episode = 1)
        leavePlayer()
        // Back on the film's own page, it plays when asked to, not by itself.
        device.pressBack()
        await(card("Other-1"))
        await(view("video_title").text("Vue-2"))
        SystemClock.sleep(3_000)
        assertFalse(device.hasObject(view("player")))
        tap(view("play_video"))
        assertPlays("Vue-2", episode = 1)
        leavePlayer()
        device.pressBack()
        await(card("Other-1"))
        device.pressBack()
        await(watchedCard("Vue-2"))
    }

    @Test
    fun filmListedAsItsOnlyEpisodePlays() {
        for (number in 1..2) {
            start(BrowserActivity.intent(context, site.url + "singles"))
            tap(card("Single $number"))
            assertPlays("Single-$number", 1)
            leavePlayer()
        }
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
        await(view("title").text("Gone 1 · Episode 1"))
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
