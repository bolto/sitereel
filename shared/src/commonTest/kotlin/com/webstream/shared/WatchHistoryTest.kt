package com.webstream.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class WatchHistoryTest {

    private fun scripted(title: String, page: String) = PageLink(title, "$page#video=$title", scripted = true)

    @Test
    fun knowsScriptedVideoInEveryListButNotOnAnotherSite() {
        val key = WatchHistory.videoKey("a.example", scripted("Dune", "https://a.example/films"))
        assertEquals(key, WatchHistory.videoKey("a.example", scripted("Dune", "https://a.example/new")))
        assertNotEquals(key, WatchHistory.videoKey("b.example", scripted("Dune", "https://b.example/films")))
    }

    @Test
    fun tellsEpisodesOfTwoSeriesApart() {
        val first = scripted("Episode 1", "https://a.example/x")
        assertNotEquals(WatchHistory.episodeKeys("a", "One", first), WatchHistory.episodeKeys("a", "Two", first))
    }

    @Test
    fun knowsEpisodeWhetherLinkedOrScripted() {
        val linked = WatchHistory.episodeKeys("a", "One", PageLink("Episode 1", "https://a.example/play/1"))
        val byScript = WatchHistory.episodeKeys("a", "One", scripted("Episode 1", "https://a.example/one"))
        assertEquals(byScript, linked.intersect(byScript.toSet()).toList())
    }

    @Test
    fun knowsLinkedVideoByItsAddress() =
        assertEquals("https://a.example/v/1", WatchHistory.videoKey("a.example", PageLink("Dune", "https://a.example/v/1#top")))

    @Test
    fun keepsTheLatestAndSurvivesStorage() {
        val history = WatchHistory().with((0..WatchHistory.MOST).map { "$it" }).with(listOf("1"))
        assertEquals(WatchHistory.MOST, history.keys.size)
        assertEquals("1", history.keys.last())
        assertEquals(history, WatchHistory.parse(history.serialize()))
        assertEquals(WatchHistory(), WatchHistory.parse("{"))
    }
}
