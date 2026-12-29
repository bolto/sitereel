package com.webstream.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** The videos and episodes that have played, as keys from [videoKey] and [episodeKeys], latest last. */
@Serializable
data class WatchHistory(val keys: Set<String> = emptySet()) {

    fun with(played: Collection<String>): WatchHistory =
        WatchHistory((keys - played.toSet() + played).toList().takeLast(MOST).toSet())

    fun serialize(): String = Json.encodeToString(this)

    companion object {
        const val MOST = 5000

        fun parse(text: String?): WatchHistory = try {
            text?.let { Json.decodeFromString<WatchHistory>(it) } ?: WatchHistory()
        } catch (_: IllegalArgumentException) {
            WatchHistory()
        }

        fun pageKey(url: String): String = url.substringBefore('#')

        /** One opened by script has no address, so it is known by its title, which is the same in every list. */
        fun videoKey(host: String, video: PageLink): String =
            if (video.scripted) "$host\t${video.title}" else pageKey(video.url)

        /**
         * Any of these tells that the episode has played. Always by its name too, as one page of a series may
         * link to it while another opens it by script. [series] is the title of the video it belongs to, as
         * all series have an episode 1.
         */
        fun episodeKeys(host: String, series: String, episode: PageLink): List<String> =
            listOfNotNull("$host\t$series\t${episode.title}", pageKey(episode.url).takeIf { !episode.scripted })
    }
}
