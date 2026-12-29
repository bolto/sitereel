package com.webstream.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StreamDetectorTest {

    private fun typeOf(url: String, site: Site? = null) = StreamDetector.detect(url, emptyMap(), site)?.type

    @Test
    fun recognisesStreamTypes() {
        assertEquals(StreamType.HLS, typeOf("https://cdn.example.com/a/index.m3u8"))
        assertEquals(StreamType.HLS, typeOf("https://cdn.example.com/INDEX.M3U8?t=1#x"))
        assertEquals(StreamType.DASH, typeOf("http://cdn.example.com/a.mpd"))
        assertEquals(StreamType.FILE, typeOf("https://cdn.example.com/movie.mp4?sig=a/b.c"))
    }

    @Test
    fun ignoresEverythingElse() {
        listOf(
            "https://example.com/",
            "https://example.mov",
            "https://example.com/app.js",
            "https://cdn.example.com/seg-1.ts",
            "https://cdn.example.com/seg-1.m4s",
            "https://example.com/player.html?url=https://cdn.example.com/a.m3u8",
            "blob:https://example.com/a.mp4",
        ).forEach { assertNull(typeOf(it), it) }
    }

    @Test
    fun keepsOnlyHeadersThePlayerNeeds() {
        val sent = mapOf("Referer" to "https://example.com/", "User-Agent" to "UA", "Range" to "bytes=0-")
        val stream = StreamDetector.detect("https://cdn.example.com/a.m3u8", sent, null)
        assertEquals(mapOf("Referer" to "https://example.com/", "User-Agent" to "UA"), stream?.headers)
    }

    @Test
    fun appliesSiteRules() {
        val site = Site(
            id = "x", name = mapOf("en" to "X"), url = "https://example.com", hosts = listOf("example.com"),
            streamRules = listOf(StreamRule("/playlist\\?id=", StreamType.HLS)),
            ignore = listOf("/ads/"),
            headers = mapOf("referer" to "https://site/"),
        )
        assertEquals(StreamType.HLS, typeOf("https://cdn.net/playlist?id=5", site))
        assertNull(typeOf("https://cdn.net/playlist?id=5"))
        assertNull(typeOf("https://cdn.net/ads/a.mp4", site))
        val stream = StreamDetector.detect("https://cdn.net/a.mp4", mapOf("Referer" to "https://page/"), site)
        assertEquals(mapOf("referer" to "https://site/"), stream?.headers)
    }

    @Test
    fun trustsThePagesOwnPlayer() {
        assertEquals(StreamType.FILE, StreamDetector.fromPlayer("https://x.com/get?id=1", emptyMap(), null)?.type)
        assertEquals(StreamType.HLS, StreamDetector.fromPlayer("https://x.com/a.m3u8", emptyMap(), null)?.type)
        assertNull(StreamDetector.fromPlayer("blob:https://x.com/1", emptyMap(), null))
    }

    @Test
    fun showsReadableChineseFileNames() {
        val url = "https://cdn.example.com/x/%E7%94%B5%E5%BD%B1/%E7%AC%AC1%E9%9B%86.mp4?t=1"
        assertEquals("cdn.example.com/电影/第1集.mp4", StreamDetector.detect(url, emptyMap(), null)?.displayName)
    }
}
